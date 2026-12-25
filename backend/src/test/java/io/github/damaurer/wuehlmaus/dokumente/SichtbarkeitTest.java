package io.github.damaurer.wuehlmaus.dokumente;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/** Wer sieht was? Jede Prüfung fragt das Backend und den Zeilenschutz getrennt. */
@SpringBootTest
@Import(Datenbankcontainer.class)
class SichtbarkeitTest {

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private Dokumente dokumente;

    @Autowired
    private TransactionTemplate transaktion;

    private Testdokumente daten;
    private UUID erika;
    private UUID max;
    private UUID lena;

    @BeforeEach
    void legePersonenAn() {
        daten = new Testdokumente(jdbc);
        erika = daten.person("Erika");
        max = daten.person("Max");
        lena = daten.person("Lena");
    }

    @Test
    void ohneBeschraenkungSehenAlleAlles() {
        UUID ordner = daten.ordner(null);

        assertOrdner(ordner, erika, max, lena);
        assertDokument(daten.dokument(ordner, erika), erika, max, lena);
    }

    @Test
    void imEingangSiehtEsNurWerEsEingeliefertHat() {
        UUID dokument = daten.dokument(null, erika);
        assertDokument(dokument, erika);
        assertDokument(daten.dokument(null, null));

        daten.aendere("update dokument set ordner_id = ? where id = ?", daten.ordner(null), dokument);
        assertDokument(dokument, erika, max, lena);

        daten.aendere("update dokument set ordner_id = null where id = ?", dokument);
        assertDokument(dokument, erika);
    }

    @Test
    void auchImEingangGiltDieEigeneBeschraenkung() {
        UUID dokument = daten.dokument(null, erika);
        daten.beschraenkeDokument(dokument, max);

        assertDokument(dokument);
    }

    @Test
    void beschraenkungVererbtSichAufAllesDarunter() {
        UUID oben = daten.ordner(null);
        UUID mitte = daten.ordner(oben);
        UUID unten = daten.ordner(mitte);
        UUID vorher = daten.dokument(unten, null);

        daten.beschraenkeOrdner(oben, erika, max);
        UUID nachher = daten.dokument(unten, null);
        UUID neuerOrdner = daten.ordner(unten);

        for (UUID ordner : List.of(oben, mitte, unten, neuerOrdner)) {
            assertOrdner(ordner, erika, max);
        }
        assertDokument(vorher, erika, max);
        assertDokument(nachher, erika, max);

        // Darunter noch enger. Lena steht dort zwar, darf aber oben nicht hinein.
        daten.beschraenkeOrdner(unten, erika, lena);
        assertOrdner(mitte, erika, max);
        assertOrdner(unten, erika);
        assertDokument(vorher, erika);

        daten.aendere("update ordner set beschraenkt_selbst = false where id = ?", oben);
        assertOrdner(mitte, erika, max, lena);
        assertDokument(vorher, erika, lena);
    }

    @Test
    void einUmzugUebernimmtDieRechteDesNeuenOrts() {
        UUID geschuetzt = daten.ordner(null);
        daten.beschraenkeOrdner(geschuetzt, erika);
        UUID ordner = daten.ordner(null);
        UUID dokument = daten.dokument(ordner, null);

        daten.aendere("update ordner set eltern_id = ? where id = ?", geschuetzt, ordner);
        assertOrdner(ordner, erika);
        assertDokument(dokument, erika);

        daten.aendere("update dokument set ordner_id = ? where id = ?", daten.ordner(null), dokument);
        assertDokument(dokument, erika, max, lena);
    }

    @Test
    void einDokumentKannEngerBeschraenktSeinAberNieWeiter() {
        UUID ordner = daten.ordner(null);
        UUID dokument = daten.dokument(ordner, null);

        daten.beschraenkeDokument(dokument, erika, lena);
        assertDokument(dokument, erika, lena);
        assertOrdner(ordner, erika, max, lena);

        daten.beschraenkeOrdner(ordner, erika, max);
        assertDokument(dokument, erika);
        assertDokument(daten.dokument(ordner, null), erika, max);
    }

    @Test
    void gruppenWirkenSofort() {
        UUID gruppe = daten.gruppe(erika, max);
        UUID ordner = daten.ordner(null);
        UUID imOrdner = daten.dokument(ordner, null);
        UUID einzeln = daten.dokument(daten.ordner(null), null);
        daten.beschraenkeOrdner(ordner);
        daten.beschraenkeDokument(einzeln);
        daten.aendere("insert into zugriff (ordner_id, gruppe_id) values (?, ?)", ordner, gruppe);
        daten.aendere("insert into zugriff (dokument_id, gruppe_id) values (?, ?)", einzeln, gruppe);
        for (UUID dokument : List.of(imOrdner, einzeln)) {
            assertDokument(dokument, erika, max);
        }

        daten.aendere("delete from gruppe_person where gruppe_id = ? and person_id = ?", gruppe, max);
        daten.aendere("insert into gruppe_person (gruppe_id, person_id) values (?, ?)", gruppe, lena);
        assertOrdner(ordner, erika, lena);
        for (UUID dokument : List.of(imOrdner, einzeln)) {
            assertDokument(dokument, erika, lena);
        }
    }

    @Test
    void fehlenAlleBerechtigtenSiehtEsNiemand() {
        UUID gruppe = daten.gruppe(max);
        UUID ordner = daten.ordner(null);
        UUID imOrdner = daten.dokument(ordner, null);
        UUID einzeln = daten.dokument(daten.ordner(null), null);
        UUID imEingang = daten.dokument(null, max);
        daten.beschraenkeOrdner(ordner);
        daten.aendere("insert into zugriff (ordner_id, gruppe_id) values (?, ?)", ordner, gruppe);
        daten.beschraenkeDokument(einzeln, max);
        assertDokument(imOrdner, max);
        assertDokument(einzeln, max);

        daten.aendere("delete from person where id = ?", max);

        assertOrdner(ordner);
        for (UUID dokument : List.of(imOrdner, einzeln, imEingang)) {
            assertDokument(dokument);
        }
        assertThatThrownBy(() -> daten.aendere("delete from gruppe where id = ?", gruppe))
                .rootCause()
                .hasMessageContaining("violates");
        assertDokument(imOrdner);
    }

    @Test
    @Timeout(60)
    void gleichzeitigesAblegenUndBeschraenkenLaesstNichtsOffen() throws Exception {
        UUID ordner = daten.ordner(null);
        UUID zuerstAbgelegt = daten.dokument(null, null);
        nacheinanderOffen(
                () -> daten.aendere("update dokument set ordner_id = ? where id = ?", ordner, zuerstAbgelegt),
                () -> daten.beschraenkeOrdner(ordner, erika));
        assertDokument(zuerstAbgelegt, erika);

        UUID zweiterOrdner = daten.ordner(null);
        UUID danachAbgelegt = daten.dokument(null, null);
        nacheinanderOffen(
                () -> daten.beschraenkeOrdner(zweiterOrdner, erika),
                () -> daten.aendere("update dokument set ordner_id = ? where id = ?", zweiterOrdner, danachAbgelegt));
        assertDokument(danachAbgelegt, erika);
    }

    @Test
    void einOrdnerLiegtNieInSichSelbst() {
        UUID oben = daten.ordner(null);
        UUID unten = daten.ordner(daten.ordner(oben));

        for (UUID ziel : List.of(oben, unten)) {
            assertThatThrownBy(() -> daten.aendere("update ordner set eltern_id = ? where id = ?", ziel, oben))
                    .rootCause()
                    .hasMessageContaining("in sich selbst");
        }
    }

    @Test
    void berechnetesAendertNiemandVonHand() {
        UUID ordner = daten.ordner(null);
        UUID dokument = daten.dokument(ordner, erika);
        for (String befehl : List.of(
                "update dokument set beschraenkt = false",
                "update ordner set beschraenkt = false",
                "delete from dokument_sichtbar",
                "delete from ordner_sichtbar")) {
            assertThatThrownBy(() -> daten.aendere(befehl)).rootCause().hasMessageContaining("permission denied");
        }
        for (String befehl : List.of(
                "update dokument set beschraenkt_selbst = false",
                "update dokument set titel = 'neu'",
                "delete from zugriff",
                "select * from zugriff",
                "select * from gruppe",
                "select berechne_dokumente('{}')")) {
            assertThatThrownBy(() -> Zugriff.alsPerson(
                            erika, () -> jdbc.sql(befehl).query().listOfRows()))
                    .rootCause()
                    .hasMessageContaining("permission denied");
        }
        // Beim Anlegen mitgegebene Werte zählen nicht.
        daten.beschraenkeOrdner(ordner, erika);
        UUID untergeschoben = daten.neu(
                "insert into dokument (titel, ordner_id, beschraenkt) values ('x', ?, false) returning id", ordner);
        assertDokument(untergeschoben, erika);
        assertDokument(dokument, erika);
    }

    @Test
    void vorfilterZeigtEigeneUndGemeinsame() {
        UUID ordner = daten.ordner(null);
        UUID vonErika = daten.dokument(ordner, null);
        UUID vonMax = daten.dokument(ordner, erika);
        UUID gemeinsam = daten.dokument(ordner, null);
        UUID ohneBesitzer = daten.dokument(ordner, erika);
        UUID imEingang = daten.dokument(null, erika);
        daten.aendere("insert into dokument_besitzer values (?, ?), (?, ?)", vonErika, erika, vonMax, max);
        daten.aendere("update dokument set gemeinsam = true where id = ?", gemeinsam);

        Set<UUID> angelegt = Set.of(vonErika, vonMax, gemeinsam, ohneBesitzer, imEingang);
        assertThat(liste(erika, erika, angelegt)).containsExactly(imEingang, gemeinsam, vonErika);
        assertThat(liste(erika, max, angelegt)).containsExactly(gemeinsam, vonMax);
        assertThat(liste(max, erika, angelegt)).containsExactly(gemeinsam, vonErika);
        assertThat(liste(max, null, angelegt)).containsExactly(ohneBesitzer, gemeinsam, vonMax, vonErika);
    }

    @Test
    void blaettertDurchAlleDokumente() {
        UUID ordner = daten.ordner(null);
        for (int i = 0; i < 51; i++) {
            daten.aendere("insert into dokument_besitzer values (?, ?)", daten.dokument(ordner, null), lena);
        }
        long gemeinsame = Zugriff.alsDienst(() -> jdbc.sql("select count(*) from dokument where gemeinsam")
                .query(Long.class)
                .single());

        Dokumente.Dokumentliste erste =
                Zugriff.alsPerson(max, () -> dokumente.liste(max, Vorfilter.von(lena), null, null, 0));
        Dokumente.Dokumentliste zweite =
                Zugriff.alsPerson(max, () -> dokumente.liste(max, Vorfilter.von(lena), null, null, 1));

        assertThat(erste.gesamt()).isEqualTo(51 + gemeinsame);
        assertThat(erste.dokumente()).hasSize(50);
        assertThat(zweite.dokumente()).hasSize((int) (1 + gemeinsame)).doesNotContainAnyElementsOf(erste.dokumente());
    }

    @Test
    void nenntAbsenderBesitzerUndOrtDerDatei() {
        UUID dokument = daten.dokument(daten.ordner(null), null);
        UUID absender = daten.neu("insert into absender (name) values ('Stadtwerke ' || uuidv7()) returning id");
        daten.aendere("insert into dokument_besitzer values (?, ?), (?, ?)", dokument, max, dokument, erika);
        daten.aendere("update dokument set absender_id = ? where id = ?", absender, dokument);
        legeAb(dokument, "Energie/2025/strom.pdf");

        Dokumente.Dokument gefunden = Zugriff.alsPerson(lena, () -> dokumente.finde(lena, List.of(dokument)))
                .getFirst();

        assertThat(gefunden.absender()).startsWith("Stadtwerke ");
        assertThat(gefunden.besitzer()).containsExactly("Erika", "Max");
        assertThat(gefunden.pfad()).isEqualTo("Energie/2025/strom.pdf");
    }

    @Test
    void zeigtWasInEinemOrdnerUndDarunterLiegt() {
        UUID ordner = daten.ordner(null);
        String oben = "Ver_sicherung % " + UUID.randomUUID();
        UUID direkt = daten.dokument(ordner, null);
        UUID darunter = daten.dokument(ordner, null);
        UUID aehnlich = daten.dokument(ordner, null);
        UUID verschwunden = daten.dokument(ordner, null);
        legeAb(direkt, oben + "/a.pdf");
        legeAb(darunter, oben + "/2025/b.pdf");
        legeAb(aehnlich, oben + " alt/c.pdf");
        legeAb(verschwunden, oben + "/d.pdf");
        daten.aendere("update datei set vermisst_seit = now() where dokument_id = ?", verschwunden);

        assertThat(imOrdner(oben)).containsExactly(darunter, direkt);
        assertThat(imOrdner(oben + "/2025")).containsExactly(darunter);
    }

    private void legeAb(UUID dokument, String pfad) {
        UUID quelle = daten.neu(
                "insert into quelle (art, name, pfad) select 'ordner', id, id from gen_random_uuid() id returning id");
        daten.aendere("""
                insert into datei (dokument_id, quelle_id, pfad, sha256, groesse, mime)
                values (?, ?, ?, sha256('x'), 1, 'application/pdf')
                """, dokument, quelle, pfad);
    }

    private List<UUID> imOrdner(String verzeichnis) {
        return Zugriff.alsPerson(max, () -> dokumente.liste(max, Vorfilter.ALLE, verzeichnis, null, 0))
                .dokumente()
                .stream()
                .map(Dokumente.Dokument::id)
                .toList();
    }

    /** Beginnt das zweite, während das erste noch nicht abgeschlossen ist. */
    private void nacheinanderOffen(Runnable erstes, Runnable zweites) throws Exception {
        CompletableFuture<Void> nebenher = new CompletableFuture<>();
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            erstes.run();
            Thread.ofVirtual().start(() -> {
                try {
                    zweites.run();
                    nebenher.complete(null);
                } catch (Throwable e) {
                    nebenher.completeExceptionally(e);
                }
            });
            warteBisJemandWartet();
            return null;
        }));
        nebenher.get(30, TimeUnit.SECONDS);
    }

    private void warteBisJemandWartet() {
        while (jdbc.sql("select count(*) from pg_locks where locktype = 'advisory' and not granted")
                        .query(Long.class)
                        .single()
                == 0) {
            Thread.onSpinWait();
        }
    }

    private List<UUID> liste(UUID ich, UUID besitzer, Set<UUID> nur) {
        return Zugriff.alsPerson(ich, () -> dokumente.liste(ich, Vorfilter.von(besitzer), null, null, 0))
                .dokumente()
                .stream()
                .map(Dokumente.Dokument::id)
                .filter(nur::contains)
                .toList();
    }

    private void assertDokument(UUID dokument, UUID... sichtbarFuer) {
        assertThat(werSieht("dokument", dokument)).as("Zeilenschutz").containsExactlyInAnyOrder(sichtbarFuer);
        long nummer = daten.nummer(dokument);
        assertThat(alle().filter(person -> backendZeigt(person, nummer)))
                .as("Backend ohne Zeilenschutz")
                .containsExactlyInAnyOrder(sichtbarFuer);
    }

    private void assertOrdner(UUID ordner, UUID... sichtbarFuer) {
        assertThat(werSieht("ordner", ordner)).containsExactlyInAnyOrder(sichtbarFuer);
    }

    private Set<UUID> werSieht(String tabelle, UUID id) {
        String abfrage = "select count(*) from " + tabelle + " where id = ?";
        assertThat(jdbc.sql(abfrage).param(id).query(Long.class).single())
                .as("ohne angemeldete Person")
                .isZero();
        return alle().filter(person -> Zugriff.alsPerson(
                                person,
                                () -> jdbc.sql(abfrage)
                                        .param(id)
                                        .query(Long.class)
                                        .single())
                        == 1)
                .collect(Collectors.toSet());
    }

    /** Mit der Dienstrolle ist der Zeilenschutz aus, es zählt nur die Bedingung in der Abfrage. */
    private boolean backendZeigt(UUID person, long nummer) {
        return Zugriff.alsDienst(() -> {
            try {
                dokumente.finde(person, nummer);
                return true;
            } catch (NichtGefunden e) {
                return false;
            }
        });
    }

    private Stream<UUID> alle() {
        return Stream.of(erika, max, lena);
    }
}
