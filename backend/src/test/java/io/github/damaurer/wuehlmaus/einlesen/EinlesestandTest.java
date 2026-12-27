package io.github.damaurer.wuehlmaus.einlesen;

import static io.github.damaurer.wuehlmaus.einlesen.BestandTest.warteBis;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Kategorien;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.einlesen.Einlesestand.Gescheitert;
import io.github.damaurer.wuehlmaus.einlesen.Einlesestand.Grund;
import io.github.damaurer.wuehlmaus.einlesen.Einlesestand.Stand;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Dateien aus einem echten Ordner und von Hand angelegte Stände, für die es keine Dateien braucht. */
@SpringBootTest(
        properties = {
            "wuehlmaus.bestand.takt=100ms",
            "wuehlmaus.bestand.durchsicht=500ms",
            "wuehlmaus.bestand.ruhe=200ms",
            // Hier soll auch Beschädigtes gleich ankommen.
            "wuehlmaus.bestand.unvollstaendig=0s",
            "wuehlmaus.auftraege.nachfrage=50ms"
        })
@Import(Datenbankcontainer.class)
class EinlesestandTest {

    private static final Path BEISPIELE = Path.of("src/test/resources/dokumente");

    @TempDir
    private static Path bestand;

    @DynamicPropertySource
    static void ordner(DynamicPropertyRegistry angaben) {
        angaben.add("wuehlmaus.bestand.ordner", bestand::toString);
    }

    @BeforeAll
    static void legeEtwasHinein() throws IOException {
        Files.writeString(bestand.resolve("immer da.txt"), "immer da");
    }

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private Einlesestand einlesestand;

    @Autowired
    private Dokumente dokumente;

    @Autowired
    private Kategorien kategorien;

    private Testdokumente daten;
    private UUID verwalter;
    private UUID andere;

    @BeforeEach
    void legePersonenAn() {
        daten = new Testdokumente(jdbc);
        aendere("""
                insert into person (anmeldename, name, passwort_hash, rolle)
                values ('erika', 'Erika', 'hash', 'verwalter') on conflict do nothing
                """);
        verwalter = id("select id from person where anmeldename = 'erika'");
        andere = daten.person("Max");
    }

    @Test
    void eineBeschaedigteDateiStehtNurInDerListe() throws Exception {
        String name = lege("kaputt.pdf");
        String brief = lege("brief.pdf");

        warteBis(() -> assertThat(gescheiterte(verwalter, name)).singleElement().satisfies(eintrag -> {
            assertThat(eintrag.grund()).isEqualTo(Grund.BESCHAEDIGT);
            assertThat(eintrag.nummer()).isNotNull();
            assertThat(eintrag.seit()).isNotNull();
        }));
        warteBis(() -> assertThat(titel(verwalter)).contains(ohneEndung(brief)));

        assertThat(titel(verwalter)).doesNotContain(ohneEndung(name));
        assertThat(gescheiterte(verwalter, brief)).isEmpty();
        assertThat(stand(andere)).isEqualTo(new Stand(0, 0, 0, 0, 0));
        assertThat(gescheiterte(andere, name)).isEmpty();
    }

    @Test
    void mitTitelUndKategorieStehtSieBeiDenDokumenten() throws Exception {
        String name = lege("kaputt.docx");
        warteBis(() -> assertThat(gescheiterte(verwalter, name)).hasSize(1));
        long nummer = gescheiterte(verwalter, name).getFirst().nummer();
        String kategorie = "Garten " + UUID.randomUUID();
        long vorher = stand(verwalter).vonHand();

        assertThatThrownBy(() -> ergaenze(verwalter, nummer, "Alter Mietvertrag", kategorie))
                .isInstanceOfSatisfying(
                        Abgelehnt.class, a -> assertThat(Deutsch.von(a.text())).contains("noch nicht", "„Wohnen“"));
        assertThat(kategorien(verwalter)).doesNotContain(kategorie);
        ergaenze(verwalter, nummer, "  Alter\nMietvertrag " + name, " " + kategorie + " ", true);

        assertThat(gescheiterte(verwalter, name)).isEmpty();
        assertThat(stand(verwalter).vonHand()).isEqualTo(vorher + 1);
        assertThat(titel(verwalter)).contains("Alter Mietvertrag " + name);
        var einzelheiten = Zugriff.alsPerson(verwalter, () -> dokumente.einzelheiten(verwalter, nummer));
        assertThat(einzelheiten.kategorie()).isEqualTo(kategorie);
        assertThat(einzelheiten.unlesbar()).isTrue();
        // Auch der Name einer Kategorie verrät etwas.
        assertThat(kategorien(verwalter)).contains("Steuern", kategorie);
        assertThat(kategorien(andere)).contains("Steuern").doesNotContain(kategorie);
        assertThat(Zugriff.alsPerson(
                        verwalter,
                        () -> jdbc.sql("select count(*) from protokoll where nachher ->> 'titel' = ?")
                                .param("Alter Mietvertrag " + name)
                                .query(Long.class)
                                .single()))
                .isOne();

        ergaenze(verwalter, nummer, "Mietvertrag " + name, "sTEUERN");
        assertThat(Zugriff.alsPerson(verwalter, () -> dokumente.einzelheiten(verwalter, nummer))
                        .kategorie())
                .isEqualTo("Steuern");
        assertThatThrownBy(() -> ergaenze(verwalter, nummer, " \n", null)).isInstanceOf(Abgelehnt.class);
        assertThatThrownBy(() -> ergaenze(andere, nummer, "Fremd", null)).isInstanceOf(NichtGefunden.class);
    }

    @Test
    void erneutVersuchenLiestDieDateiNochEinmal() throws Exception {
        String name = lege("geschuetzt.pdf");
        warteBis(() -> assertThat(gescheiterte(verwalter, name)).hasSize(1));
        Gescheitert vorher = gescheiterte(verwalter, name).getFirst();
        assertThat(vorher.grund()).isEqualTo(Grund.PASSWORT);
        assertThatThrownBy(() -> versucheErneut(andere, vorher.id())).isInstanceOf(NichtGefunden.class);

        versucheErneut(verwalter, vorher.id());

        warteBis(() -> assertThat(gescheiterte(verwalter, name))
                .singleElement()
                .satisfies(eintrag -> assertThat(eintrag.seit()).isAfter(vorher.seit())));
    }

    @Test
    void eineNichtZuOeffnendeDateiSiehtNurDerVerwalterDerDasDokumentBekaeme() throws Exception {
        String name = UUID.randomUUID() + ".pdf";
        warteBis(() -> assertThat(anzahl("select count(*) from quelle where art = 'bestand'"))
                .isOne());
        // Die Tagesaufgabe läuft nach dem Start im Hintergrund und wiederholt selbst, was gescheitert ist.
        warteBis(() -> assertThat(anzahl("""
                                select count(*) from auftrag
                                 where art = 'bestand_durchsehen' and zustand = 'fertig' and angaben ->> 'ordner' is null
                                """)).isPositive());
        UUID fund = id("""
                insert into fund (quelle_id, pfad, groesse, geaendert_am)
                select id, ?, 1, now() from quelle where art = 'bestand' returning id
                """, "Ordner/" + name);
        assertThat(zustand(verwalter, fund)).isEqualTo("wartend");
        gescheitert("datei_aufnehmen", "fund", fund);
        UUID zweiter = id("""
                insert into person (anmeldename, name, passwort_hash, rolle)
                values (gen_random_uuid()::text, 'Zweiter', 'hash', 'verwalter') returning id
                """);

        assertThat(gescheiterte(verwalter, name)).singleElement().satisfies(eintrag -> {
            assertThat(eintrag.grund()).isEqualTo(Grund.NICHT_GEHOLT);
            assertThat(eintrag.titel()).isEqualTo(name);
            assertThat(eintrag.nummer()).isNull();
        });
        assertThat(zustand(verwalter, fund)).isEqualTo("gescheitert");
        assertThat(gescheiterte(zweiter, name)).isEmpty();
        assertThatThrownBy(() -> versucheErneut(zweiter, fund)).isInstanceOf(NichtGefunden.class);

        versucheErneut(verwalter, fund);

        // Die Datei gibt es nicht, der neue Versuch räumt den Fund deshalb weg.
        warteBis(() -> assertThat(gescheiterte(verwalter, name)).isEmpty());
        warteBis(() -> assertThat(anzahl("select count(*) from fund where id = ?", fund))
                .isZero());
    }

    @Test
    void jedesDokumentZaehltGenauEinmalUndNichtsVerschwindet() {
        dokument("gelesen", "Text", "struktur", false);
        dokument("gelesen", "", null, false);
        UUID ungelesen = dokument(null, null, null, false);
        assertThat(stand(andere)).isEqualTo(new Stand(3, 1, 2, 0, 0));

        UUID leer = dokument("gelesen", "", "texterkennung", false);
        aendere("update dokument set unlesbar = true where id = ?", leer);
        UUID ohneErkennung = dokument("gelesen", "", null, false);
        gescheitert("text_erkennen", "dokument", ohneErkennung);
        UUID verschwunden = dokument(null, null, null, true);
        gescheitert("text_gewinnen", "dokument", ungelesen);
        // Ein alter Fehler zählt nicht mehr, wenn das Lesen inzwischen gelungen ist.
        gescheitert("text_gewinnen", "dokument", dokument("gelesen", "Text", "struktur", false));

        assertThat(stand(andere)).isEqualTo(new Stand(7, 2, 1, 4, 0));
        assertThat(alleGescheiterten(andere))
                .extracting(Gescheitert::id, Gescheitert::grund)
                .containsExactlyInAnyOrder(
                        tuple(leer, Grund.OHNE_TEXT),
                        tuple(ohneErkennung, Grund.NICHT_ABGELESEN),
                        tuple(verschwunden, Grund.DATEI_FEHLT),
                        tuple(ungelesen, Grund.NICHT_GEHOLT));
    }

    /** Legt eine Kopie mit eigenem Inhalt in den Bestand, sonst wären gleiche Beispiele dasselbe Dokument. */
    private static String lege(String beispiel) throws IOException {
        String name = UUID.randomUUID() + beispiel.substring(beispiel.lastIndexOf('.'));
        Path entwurf = Files.copy(BEISPIELE.resolve(beispiel), bestand.resolve("." + name));
        if (beispiel.startsWith("kaputt")) {
            Files.writeString(entwurf, "%" + name, StandardOpenOption.APPEND);
        }
        Files.move(entwurf, bestand.resolve(name));
        return name;
    }

    /** @param ergebnis {@code null}, solange es nicht gelesen ist, dann auch ohne Seite */
    private UUID dokument(
            @Nullable String ergebnis, @Nullable String text, @Nullable String gewinnung, boolean vermisst) {
        UUID dokument = daten.dokument(null, andere);
        UUID quelle = id(
                "insert into quelle (art, name, pfad) select 'ordner', id, id from gen_random_uuid() id returning id");
        aendere("""
                insert into datei (dokument_id, quelle_id, pfad, sha256, groesse, mime, vermisst_seit)
                values (?, ?, 'a.pdf', sha256('a'), 1, 'application/pdf', case when ? then now() end)
                """, dokument, quelle, vermisst);
        if (ergebnis != null) {
            aendere("""
                    insert into textstand (dokument_id, sha256, ergebnis, unvollstaendig)
                    values (?, sha256('a'), ?, false)
                    """, dokument, ergebnis);
            aendere(
                    "insert into seite (dokument_id, nr, text, gewinnung) values (?, 1, ?, ?::text)",
                    dokument,
                    text,
                    gewinnung);
        }
        return dokument;
    }

    private void gescheitert(String art, String angabe, UUID wert) {
        aendere("""
                insert into auftrag (art, vorrang, braucht_llm, zustand, versuche, fruehestens_am, beendet_am, angaben)
                values (?, 100, false, 'gescheitert', 5, now(), now(), jsonb_build_object(?::text, ?::uuid))
                """, art, angabe, wert);
    }

    private Stand stand(UUID person) {
        return Zugriff.alsPerson(person, einlesestand::stand);
    }

    /** Nur dieser Eintrag, denn die Zähler ändern sich nebenher durch Dateien im Ordner. */
    private String zustand(UUID person, UUID id) {
        return Zugriff.alsPerson(
                person,
                () -> jdbc.sql("select zustand from einlesestand() where id = ?")
                        .param(id)
                        .query(String.class)
                        .single());
    }

    private List<Gescheitert> alleGescheiterten(UUID person) {
        return Zugriff.alsPerson(person, () -> einlesestand.gescheiterte(0)).eintraege();
    }

    private List<Gescheitert> gescheiterte(UUID person, String name) {
        return alleGescheiterten(person).stream()
                .filter(eintrag -> eintrag.pfad() != null && eintrag.pfad().endsWith(name))
                .toList();
    }

    private void versucheErneut(UUID person, UUID id) {
        Zugriff.alsPerson(person, () -> {
            einlesestand.versucheErneut(id);
            return null;
        });
    }

    private void ergaenze(UUID person, long nummer, String titel, @Nullable String kategorie) {
        ergaenze(person, nummer, titel, kategorie, false);
    }

    private void ergaenze(UUID person, long nummer, String titel, @Nullable String kategorie, boolean neueKategorie) {
        Zugriff.alsPerson(person, () -> {
            dokumente.ergaenze(person, nummer, titel, kategorie, neueKategorie);
            return null;
        });
    }

    private List<String> kategorien(UUID person) {
        return Zugriff.alsPerson(person, kategorien::alle);
    }

    private List<String> titel(UUID person) {
        return Zugriff.alsPerson(person, () -> dokumente.liste(person, Vorfilter.ALLE, null, null, 0))
                .dokumente()
                .stream()
                .map(Dokument::titel)
                .toList();
    }

    private static String ohneEndung(String name) {
        return name.substring(0, name.lastIndexOf('.'));
    }

    private void aendere(String befehl, @Nullable Object... werte) {
        Zugriff.alsDienst(() -> jdbc.sql(befehl).params(werte).update());
    }

    private UUID id(String befehl, @Nullable Object... werte) {
        return Zugriff.alsDienst(
                () -> jdbc.sql(befehl).params(werte).query(UUID.class).single());
    }

    private long anzahl(String befehl, @Nullable Object... werte) {
        return Zugriff.alsDienst(
                () -> jdbc.sql(befehl).params(werte).query(Long.class).single());
    }
}
