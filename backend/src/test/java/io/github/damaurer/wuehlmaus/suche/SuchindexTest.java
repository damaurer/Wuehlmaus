package io.github.damaurer.wuehlmaus.suche;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.modelle.EingebautesModell;
import io.github.damaurer.wuehlmaus.testsatz.Testdokument;
import io.github.damaurer.wuehlmaus.testsatz.Testsatz;
import io.github.damaurer.wuehlmaus.texte.TextGelesen;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/** Vom gelesenen Text bis zum Vektor. */
@SpringBootTest(properties = {"wuehlmaus.eingebautes-modell.nachsehen=100ms", "wuehlmaus.auftraege.nachfrage=50ms"})
@Import(Datenbankcontainer.class)
class SuchindexTest {

    private static final ModellAttrappe MODELL = starte();

    @DynamicPropertySource
    static void adresse(DynamicPropertyRegistry angaben) {
        angaben.add("wuehlmaus.eingebautes-modell.adresse", MODELL::adresse);
    }

    @AfterAll
    static void beende() {
        MODELL.close();
    }

    private record Zeile(int seite, int nr, String text, String modell, boolean mitVektor) {}

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private Abschnitte abschnitte;

    @Autowired
    private EingebautesModell eingebautesModell;

    @Autowired
    private ApplicationEventPublisher ereignisse;

    @Autowired
    private TransactionTemplate transaktion;

    private Testdokumente daten;

    @BeforeEach
    void raeumeAuf() throws InterruptedException {
        MODELL.modell = "probe-1";
        MODELL.werte = 1024;
        MODELL.laedtNoch = false;
        daten = new Testdokumente(jdbc);
        warteBis(() -> assertThat(eingebautesModell.name()).contains("probe-1"));
    }

    @Test
    void alleAbschnitteDerTestdokumenteBekommenEinenVektor() throws Exception {
        List<UUID> dokumente = Testsatz.dokumente().stream()
                .map(Testdokument::seiten)
                .map(this::lies)
                .toList();

        warteBis(() -> assertThat(dokumente)
                .allSatisfy(dokument -> assertThat(abschnitte(dokument))
                        .isNotEmpty()
                        .allSatisfy(zeile -> assertThat(zeile.mitVektor()).isTrue())));

        for (int i = 0; i < dokumente.size(); i++) {
            List<String> seiten = Testsatz.dokumente().get(i).seiten();
            assertThat(abschnitte(dokumente.get(i)))
                    .allSatisfy(
                            zeile -> assertThat(seiten.get(zeile.seite() - 1)).contains(zeile.text()))
                    .extracting(Zeile::seite)
                    .contains(seiten.size());
        }
    }

    @Test
    void langeSeitenErgebenMehrereAbschnitteUndLeereKeinen() throws Exception {
        UUID dokument = lies(List.of("Erste Seite", "", "Langer Satz mit Müll. ".repeat(80)));

        warteBis(() -> assertThat(abschnitte(dokument))
                .extracting(Zeile::seite, Zeile::nr, Zeile::mitVektor)
                .containsExactly(tuple(1, 1, true), tuple(3, 1, true), tuple(3, 2, true)));

        assertThat(anzahl("volltext @@ websearch_to_tsquery('deutsch', 'lange Sätze')", dokument))
                .isEqualTo(2);
    }

    @Test
    void einNeuGelesenerTextErsetztDieAbschnitte() throws Exception {
        UUID dokument = lies(List.of("alter Stand", "zweite Seite"));
        warteBis(() -> assertThat(abschnitte(dokument)).hasSize(2));

        schreibe(dokument, List.of("neuer Stand"));

        warteBis(() -> assertThat(abschnitte(dokument))
                .extracting(Zeile::text, Zeile::mitVektor)
                .containsExactly(tuple("neuer Stand", true)));
    }

    /** Lange Scans werden in Etappen erkannt. Was schon einen Vektor hat, bleibt dabei stehen. */
    @Test
    void spaeterErkannteSeitenKommenDazu() throws Exception {
        UUID dokument = lies(List.of("", "schon da"));
        warteBis(() ->
                assertThat(abschnitte(dokument)).extracting(Zeile::mitVektor).containsExactly(true));
        UUID vorher = id(dokument, 2);

        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            jdbc.sql("update seite set text = 'nachgereicht' where dokument_id = ? and nr = 1")
                    .param(dokument)
                    .update();
            ereignisse.publishEvent(new TextGelesen(dokument));
            return true;
        }));

        warteBis(() -> assertThat(abschnitte(dokument))
                .extracting(Zeile::text, Zeile::mitVektor)
                .containsExactly(tuple("nachgereicht", true), tuple("schon da", true)));
        assertThat(id(dokument, 2)).isEqualTo(vorher);
    }

    @Test
    void einAnderesModellBautDenIndexNeuAuf() throws Exception {
        UUID dokument = lies(List.of("bleibt gleich"));
        warteBis(
                () -> assertThat(abschnitte(dokument)).extracting(Zeile::modell).containsExactly("probe-1"));
        String vorher = vektor(dokument);

        MODELL.modell = "probe-2";

        warteBis(
                () -> assertThat(abschnitte(dokument)).extracting(Zeile::modell).containsExactly("probe-2"));
        assertThat(vektor(dokument)).isNotEqualTo(vorher);
        // Danach ist Ruhe: Der Wächter prüft weiter, rechnet aber nichts doppelt.
        warteBis(() -> assertThat(Zugriff.alsDienst(
                        () -> jdbc.sql("select count(*) from abschnitt where vektor_modell is distinct from 'probe-2'")
                                .query(Long.class)
                                .single()))
                .isZero());
    }

    @Test
    void ohneModellWartetNurDerVektorUndNichtsScheitert() throws Exception {
        MODELL.laedtNoch = true;
        warteBis(() -> assertThat(eingebautesModell.hinweis()).isPresent());

        UUID dokument = lies(List.of("kommt trotzdem an"));
        warteBis(() ->
                assertThat(abschnitte(dokument)).extracting(Zeile::mitVektor).containsExactly(false));

        MODELL.laedtNoch = false;

        warteBis(() ->
                assertThat(abschnitte(dokument)).extracting(Zeile::mitVektor).containsExactly(true));
        assertThat(eingebautesModell.hinweis()).isEmpty();
        assertThat(Zugriff.alsDienst(() -> jdbc.sql("select count(*) from auftrag where letzter_fehler is not null")
                        .query(Long.class)
                        .single()))
                .isZero();
    }

    @Test
    void neueDokumenteKommenVorDemAltbestand() throws Exception {
        MODELL.laedtNoch = true;
        warteBis(() -> assertThat(eingebautesModell.hinweis()).isPresent());
        UUID alt = daten.dokument(null, null);
        Zugriff.alsDienst(() -> jdbc.sql("update dokument set altbestand = true where id = ?")
                .param(alt)
                .update());
        schreibe(alt, List.of("alt, Seite 1", "alt, Seite 2"));
        warteBis(() -> assertThat(abschnitte(alt)).hasSize(2));

        UUID neu = lies(List.of("neu, Seite 1", "neu, Seite 2"));
        warteBis(() -> assertThat(abschnitte(neu)).hasSize(2));

        assertThat(Zugriff.alsDienst(() -> abschnitte.ohneVektor("probe-1", 4)))
                .extracting(Abschnitte.Abschnitt::text)
                .containsExactly("neu, Seite 1", "neu, Seite 2", "alt, Seite 1", "alt, Seite 2");
        assertThat(vorrang(neu)).isLessThan(vorrang(alt));
    }

    @Test
    void einTextDenDasModellAblehntHaeltDieUebrigenNichtAuf() throws Exception {
        UUID dokument = lies(List.of("unverdaulich", "danach"));

        warteBis(() -> assertThat(abschnitte(dokument))
                .extracting(Zeile::modell, Zeile::mitVektor)
                .containsExactly(tuple("probe-1", false), tuple("probe-1", true)));
    }

    /** Aus einem Zeichen werden beim Umformen achtzehn. Das Modell nimmt nicht beliebig viele an. */
    @Test
    void auchTextDerBeimUmformenWaechstBekommtEinenVektor() throws Exception {
        UUID dokument = lies(List.of("\ufdfa".repeat(1000)));

        warteBis(() ->
                assertThat(abschnitte(dokument)).extracting(Zeile::mitVektor).containsExactly(true));
    }

    @Test
    void einModellMitAndererLaengeGiltNichtAlsBereit() throws Exception {
        MODELL.werte = 768;

        warteBis(() -> assertThat(eingebautesModell.name()).isEmpty());
    }

    @Test
    void derIndexFindetFehlendeOhneDieGanzeTabelleZuLesen() {
        String plan = Zugriff.alsDienst(() -> transaktion.execute(status -> {
            jdbc.sql("set local enable_seqscan = off").update();
            jdbc.sql("set local enable_bitmapscan = off").update();
            return String.join("\n", jdbc.sql("""
                            explain select id, text from abschnitt where vektor_modell is null
                             order by vektor_modell, altbestand, seite, nr limit 20
                            """).query(String.class).list());
        }));

        assertThat(plan).contains("abschnitt_vektor_modell").doesNotContain("Sort");
    }

    private UUID lies(List<String> seiten) {
        UUID dokument = daten.dokument(null, null);
        schreibe(dokument, seiten);
        return dokument;
    }

    private void schreibe(UUID dokument, List<String> seiten) {
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            jdbc.sql("delete from seite where dokument_id = ?").param(dokument).update();
            for (int i = 0; i < seiten.size(); i++) {
                jdbc.sql("insert into seite (dokument_id, nr, text, gewinnung) values (?, ?, ?, 'struktur')")
                        .params(dokument, i + 1, seiten.get(i))
                        .update();
            }
            ereignisse.publishEvent(new TextGelesen(dokument));
            return true;
        }));
    }

    private List<Zeile> abschnitte(UUID dokument) {
        return Zugriff.alsDienst(
                () -> jdbc.sql("""
                        select seite, nr, text, vektor_modell as modell, vektor is not null as mit_vektor
                          from abschnitt where dokument_id = ? order by seite, nr
                        """).param(dokument).query(Zeile.class).list());
    }

    private UUID id(UUID dokument, int seite) {
        return Zugriff.alsDienst(() -> jdbc.sql("select id from abschnitt where dokument_id = ? and seite = ?")
                .params(dokument, seite)
                .query(UUID.class)
                .single());
    }

    private int vorrang(UUID dokument) {
        return Zugriff.alsDienst(() -> jdbc.sql(
                        "select vorrang from auftrag where art = 'abschnitte_bilden' and angaben ->> 'dokument' = ?")
                .param(dokument.toString())
                .query(Integer.class)
                .single());
    }

    private String vektor(UUID dokument) {
        return Zugriff.alsDienst(() -> jdbc.sql("select vektor::text from abschnitt where dokument_id = ?")
                .param(dokument)
                .query(String.class)
                .single());
    }

    private long anzahl(String bedingung, UUID dokument) {
        return Zugriff.alsDienst(() -> jdbc.sql("select count(*) from abschnitt where dokument_id = ? and " + bedingung)
                .param(dokument)
                .query(Long.class)
                .single());
    }

    private static ModellAttrappe starte() {
        try {
            return new ModellAttrappe();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private interface Pruefung {
        void pruefe();
    }

    private static void warteBis(Pruefung pruefung) throws InterruptedException {
        long ende = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (true) {
            try {
                pruefung.pruefe();
                return;
            } catch (AssertionError e) {
                if (System.nanoTime() > ende) {
                    throw e;
                }
                Thread.sleep(50);
            }
        }
    }
}
