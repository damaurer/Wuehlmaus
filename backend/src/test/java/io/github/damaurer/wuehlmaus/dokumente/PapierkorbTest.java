package io.github.damaurer.wuehlmaus.dokumente;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Papierkorb.Geloeschtes;
import io.github.damaurer.wuehlmaus.dokumente.Zuordnungen.Vorschlag;
import io.github.damaurer.wuehlmaus.dokumente.Zuordnungen.Ziel;
import io.github.damaurer.wuehlmaus.personen.Person;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

/** Der Weg eines Dokuments in den Papierkorb, zurück und endgültig hinaus, mit echten Dateien. */
@SpringBootTest(
        properties = {
            "wuehlmaus.eingang.takt=50ms",
            "wuehlmaus.bestand.takt=100ms",
            "wuehlmaus.bestand.durchsicht=300ms",
            "wuehlmaus.bestand.ruhe=200ms",
            "wuehlmaus.auftraege.nachfrage=50ms"
        })
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
@DirtiesContext // Sonst legt die Überwachung den Ordner "Eingang" wieder an, während JUnit aufräumt.
class PapierkorbTest {

    @TempDir
    private static Path ablage;

    @TempDir
    private static Path bestand;

    @DynamicPropertySource
    static void ordner(DynamicPropertyRegistry angaben) {
        angaben.add("wuehlmaus.ablage", ablage::toString);
        angaben.add("wuehlmaus.bestand.ordner", bestand::toString);
    }

    /** Damit der Bestand nie leer ist und deshalb als nicht erreichbar gilt. */
    @BeforeAll
    static void legeEtwasHinein() throws IOException {
        Files.writeString(bestand.resolve("immer da.txt"), "immer da");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper json;

    @Autowired
    private TransactionTemplate transaktion;

    @Autowired
    private PostgreSQLContainer datenbank;

    @Autowired
    private Zuordnungen zuordnungen;

    @Autowired
    private Papierkorbleerung leerung;

    private Testdokumente daten;
    private UUID erika;
    private UUID max;

    /** Steht in allem, was zu einem Dokument gehört, und sonst nirgends. */
    private String marke;

    @BeforeEach
    void beginne() throws Exception {
        daten = new Testdokumente(jdbc);
        daten.aendere("""
                insert into person (anmeldename, name, passwort_hash, rolle)
                values ('erika', 'Erika', 'hash', 'verwalter') on conflict do nothing
                """);
        erika = daten.neu("select id from person where anmeldename = 'erika'");
        max = daten.person("Max");
        marke = "zaunk" + UUID.randomUUID().toString().substring(0, 8);
        warteBis(() -> Files.isDirectory(ablage.resolve("Eingang")));
    }

    @Test
    void nachDemEndgueltigenLoeschenFindetSichInKeinerTabelleUndKeinerDateiEinRest() throws Exception {
        UUID dokument = imArchiv("Vertrag über " + marke);
        long nummer = daten.nummer(dokument);
        String anderes = "Anderes " + UUID.randomUUID();
        UUID bleibt = imArchiv(anderes);
        verteileUeberall(dokument);
        verteileUeberall(bleibt);
        warteBis(() -> findet(erika, marke, nummer));
        assertThat(tabellenMit(marke))
                .contains(
                        "dokument",
                        "seite",
                        "abschnitt",
                        "email",
                        "email_inhalt",
                        "nachricht",
                        "protokoll",
                        "versandkarte");
        assertThat(dateienMit(marke)).hasSize(4);
        List<String> vorher = tabellenMit(bleibt.toString());

        rufe(erika, delete("/api/dokumente/" + nummer), null, 204);
        // Danach heißt die Datei anders als in früheren Fehlermeldungen.
        warteBis(() -> pfad(dokument).startsWith("Beschränkt/"));
        rufe(erika, delete("/api/papierkorb/" + nummer), null, 204);
        assertThat(papierkorb(erika)).noneMatch(eintrag -> eintrag.nummer() == nummer);
        rufe(erika, post("/api/papierkorb/" + nummer + "/wiederherstellung"), null, 404);
        warteBisWeg(dokument);

        assertThat(tabellenMit(marke)).isEmpty();
        // Nur der erledigte Auftrag kennt noch die Id, bis auch er aufgeräumt wird.
        assertThat(tabellenMit(dokument.toString())).containsOnly("auftrag");
        assertThat(dateienMit(marke)).isEmpty();
        assertThat(tabellenMit(bleibt.toString())).isEqualTo(vorher);
        assertThat(dateienMit(anderes)).isNotEmpty();
    }

    @Test
    void imPapierkorbIstEsUeberallVerborgenUndKommtVollstaendigZurueck() throws Exception {
        UUID dokument = imArchiv("Vertrag über " + marke);
        long nummer = daten.nummer(dokument);
        String archiv = pfad(dokument);
        warteBis(() -> findet(erika, marke, nummer));
        UUID gespraech = gespraech(erika, dokument, "Der Vertrag über " + marke + " läuft bis Mai.");
        assertThat(rufe(erika, get("/api/gespraeche/" + gespraech), null, 200)).contains(marke);

        rufe(erika, delete("/api/dokumente/" + nummer), null, 204);

        assertThat(findet(erika, marke, nummer)).isFalse();
        for (String adresse : List.of("", "/inhalt", "/datei", "/fakten")) {
            rufe(erika, get("/api/dokumente/" + nummer + adresse), null, 404);
        }
        assertThat(rufe(erika, get("/api/dokumente?alle=true"), null, 200)).doesNotContain(marke);
        assertThat(rufe(erika, get("/api/verlauf?alle=true"), null, 200)).doesNotContain(marke);
        assertThat(rufe(erika, get("/api/gespraeche/" + gespraech), null, 200)).doesNotContain(marke);
        assertThat(eintrag(erika, nummer)).satisfies(geloescht -> {
            assertThat(geloescht.titel()).contains(marke);
            assertThat(geloescht.geloeschtVon()).isEqualTo("Erika");
            assertThat(geloescht.entferntAm()).isEqualTo(geloescht.geloeschtAm().plus(Papierkorb.FRIST));
            assertThat(geloescht.bleibt()).isEmpty();
        });
        // Auch wer den Ordner mit dem offenen Archiv öffnet, sieht die Datei nicht mehr.
        warteBis(() -> pfad(dokument).startsWith("Beschränkt/"));
        assertThat(ablage.resolve(archiv)).doesNotExist();
        rufe(erika, delete("/api/dokumente/" + nummer), null, 404);

        rufe(erika, post("/api/papierkorb/" + nummer + "/wiederherstellung"), null, 204);

        assertThat(findet(erika, marke, nummer)).isTrue();
        assertThat(rufe(erika, get("/api/gespraeche/" + gespraech), null, 200)).contains(marke);
        warteBis(() -> pfad(dokument).equals(archiv));
        assertThat(ablage.resolve(archiv)).exists();
        assertThat(papierkorb(erika)).noneMatch(eintrag -> eintrag.nummer() == nummer);
        assertThat(rufe(erika, get("/api/verlauf?dokument=" + nummer), null, 200))
                .contains("verlauf.geloescht", "verlauf.wiederhergestellt");
        String fehler = rufe(erika, post("/api/papierkorb/" + nummer + "/wiederherstellung"), null, 409);
        assertThat(Deutsch.ausFehler(fehler)).startsWith("Das liegt nicht mehr im Papierkorb");
    }

    /** Beide Dateien dürfen nur dann weg, wenn sie wirklich zu diesem Dokument gehören. */
    @Test
    void auchEinAbgebrochenerUmzugHinterlaesstKeineDatei() throws Exception {
        Path fremd = Files.writeString(ablage.resolve("Archiv/fremd " + UUID.randomUUID() + ".txt"), "fremd");
        for (boolean belegt : List.of(false, true)) {
            UUID dokument = imArchiv("Vertrag " + belegt + " über " + marke);
            Path ziel = belegt ? fremd : ablage.resolve("Archiv/Kopie " + marke + ".txt");
            if (!belegt) {
                Files.copy(ablage.resolve(pfad(dokument)), ziel);
            }
            daten.aendere("""
                    insert into dateibewegung (datei_id, von_pfad, nach_pfad, sha256)
                    select id, pfad, ?, sha256 from datei where dokument_id = ?
                    """, ablage.relativize(ziel).toString(), dokument);

            loescheEndgueltig(dokument);

            assertThat(dateienMit(marke)).isEmpty();
        }
        assertThat(fremd).hasContent("fremd");
    }

    /** In der Nachricht steckt immer auch der gelöschte Anhang. Von wem der andere kam, soll aber noch dastehen. */
    @Test
    void kamenMehrereAusEinerEMailBleibtNurAbsenderUndBetreff() throws Exception {
        UUID geloescht = imArchiv("Anhang eins " + marke);
        UUID bleibt = imArchiv("Anhang zwei " + marke);
        verteileUeberall(geloescht);
        aendere(
                "insert into email_dokument (email_id, dokument_id) select email_id, ? from email_dokument where dokument_id = ?",
                bleibt,
                geloescht);
        aendere("update email_inhalt set text = ? where nachricht_id = ?", "Im Text " + marke, "Anhang eins " + marke);
        String adresse = "/api/dokumente/" + daten.nummer(bleibt) + "/emails";
        assertThat(json.readTree(rufe(erika, get(adresse), null, 200))
                        .get(0)
                        .get("original")
                        .asBoolean())
                .isTrue();

        loescheEndgueltig(geloescht);

        assertThat(dateienMit("Betreff: Anhang eins " + marke)).isEmpty();
        var email = json.readTree(rufe(erika, get(adresse), null, 200)).get(0);
        assertThat(email.get("absender").asString()).contains(marke);
        assertThat(email.get("original").asBoolean()).isFalse();
        assertThat(Zugriff.<String, RuntimeException>alsDienst(() -> jdbc.sql(
                                "select count(text) || '/' || count(nachricht_id) from email_inhalt where email_id = ?::uuid")
                        .param(email.get("id").asString())
                        .query(String.class)
                        .single()))
                .isEqualTo("0/1");
        rufe(erika, get(adresse + "/" + email.get("id").asString() + "/datei"), null, 404);
    }

    @Test
    void nachDreissigTagenVerschwindetEsVonSelbst() throws Exception {
        UUID faellig = imArchiv("Alt " + marke);
        UUID nochNicht = imArchiv("Neu " + marke);
        for (UUID dokument : List.of(faellig, nochNicht)) {
            rufe(erika, delete("/api/dokumente/" + daten.nummer(dokument)), null, 204);
        }
        daten.aendere("update dokument set geloescht_am = now() - interval '30 days 1 minute' where id = ?", faellig);
        daten.aendere("update dokument set geloescht_am = now() - interval '29 days 23 hours' where id = ?", nochNicht);
        long nummer = daten.nummer(faellig);
        rufe(erika, post("/api/papierkorb/" + nummer + "/wiederherstellung"), null, 404);

        leere();

        warteBisWeg(faellig);
        assertThat(dateienMit("Alt " + marke)).isEmpty();
        rufe(erika, post("/api/papierkorb/" + daten.nummer(nochNicht) + "/wiederherstellung"), null, 204);
        warteBis(() -> pfad(nochNicht).startsWith("Archiv/"));
    }

    @Test
    void loeschenUndZurueckholenDarfWemEsGehoert() throws Exception {
        UUID ordner = daten.ordner(null);
        UUID lina = daten.person("Lina");
        UUID seines = daten.dokument(ordner, erika);
        daten.aendere(
                "insert into dokument_besitzer (dokument_id, person_id) values (?, ?), (?, ?)",
                seines,
                max,
                seines,
                lina);
        long nummer = daten.nummer(seines);

        // Gebracht hat sie es, aber es gehört ihm.
        String fehler = rufe(erika, delete("/api/dokumente/" + nummer), null, 409);
        assertThat(Deutsch.ausFehler(fehler)).isEqualTo("Löschen kann ein Dokument nur, wem es gehört.");
        assertThat(loeschbar(erika, nummer)).isFalse();
        assertThat(loeschbar(max, nummer)).isTrue();
        rufe(max, delete("/api/dokumente/" + nummer), null, 204);
        assertThat(papierkorb(erika)).noneMatch(eintrag -> eintrag.nummer() == nummer);
        rufe(erika, post("/api/papierkorb/" + nummer + "/wiederherstellung"), null, 404);
        rufe(erika, delete("/api/papierkorb/" + nummer), null, 404);
        // Es gehört beiden, also findet es auch die andere im Papierkorb.
        assertThat(eintrag(lina, nummer).geloeschtVon()).isEqualTo("Max");
        rufe(lina, post("/api/papierkorb/" + nummer + "/wiederherstellung"), null, 204);

        UUID gemeinsames = daten.dokument(ordner, null);
        daten.aendere("update dokument set gemeinsam = true where id = ?", gemeinsames);
        rufe(lina, delete("/api/dokumente/" + daten.nummer(gemeinsames)), null, 204);
        rufe(erika, post("/api/papierkorb/" + daten.nummer(gemeinsames) + "/wiederherstellung"), null, 204);

        // Solange es niemandem gehört, entscheidet, wer es gebracht hat.
        UUID neues = daten.dokument(null, max);
        rufe(max, delete("/api/dokumente/" + daten.nummer(neues)), null, 204);
        assertThat(papierkorb(max)).extracting(Geloeschtes::nummer).containsExactly(daten.nummer(neues));
    }

    @Test
    void beschraenktesVerraetAuchDerPapierkorbNiemandem() throws Exception {
        UUID ordner = daten.ordner(null);
        UUID einzeln = daten.dokument(ordner, null);
        daten.beschraenkeDokument(einzeln, max);
        UUID geheimerOrdner = daten.ordner(null);
        daten.beschraenkeOrdner(geheimerOrdner, max);
        UUID imOrdner = daten.dokument(geheimerOrdner, null);
        for (UUID dokument : List.of(einzeln, imOrdner)) {
            long nummer = daten.nummer(dokument);
            daten.aendere("update dokument set gemeinsam = true where id = ?", dokument);
            rufe(erika, delete("/api/dokumente/" + nummer), null, 404);
            rufe(max, delete("/api/dokumente/" + nummer), null, 204);
            assertThat(papierkorb(max)).anyMatch(eintrag -> eintrag.nummer() == nummer);
            assertThat(papierkorb(erika)).noneMatch(eintrag -> eintrag.nummer() == nummer);
            rufe(erika, post("/api/papierkorb/" + nummer + "/wiederherstellung"), null, 404);
            rufe(erika, delete("/api/papierkorb/" + nummer), null, 404);
        }
    }

    @Test
    void ausDemBestandKommtGeloeschtesNichtVonSelbstWieder() throws Exception {
        String name = "Alt " + marke + ".txt";
        Path datei = Files.writeString(bestand.resolve(name), "Bestand " + marke);
        UUID dokument = warteAufDatei("quelle_id is not null", name);
        long nummer = daten.nummer(dokument);
        rufe(erika, delete("/api/dokumente/" + nummer), null, 204);
        assertThat(eintrag(erika, nummer).bleibt()).containsExactly(name);

        // Weder unter einem anderen Namen noch mit neuem Zeitpunkt, im Papierkorb nicht und danach auch nicht.
        Files.copy(datei, bestand.resolve("Kopie 1 " + marke + ".txt"));
        warteBis(() -> vermerkte("Kopie 1 " + marke + ".txt") == 1);
        rufe(erika, delete("/api/papierkorb/" + nummer), null, 204);
        warteBisWeg(dokument);
        assertThat(datei).hasContent("Bestand " + marke);
        Files.copy(datei, bestand.resolve("Kopie 2 " + marke + ".txt"));
        warteBis(() -> vermerkte("Kopie 2 " + marke + ".txt") == 1);
        assertThat(tabellenMit(marke)).isEmpty();

        // Etwas Neues unter dem alten Namen ist ein neues Dokument.
        Files.writeString(datei, "Neuer Inhalt " + marke);
        UUID neues = warteAufDatei("quelle_id is not null", name);
        assertThat(neues).isNotEqualTo(dokument);

        // Und wer es ausdrücklich haben will, legt es in den Eingang.
        Files.copy(bestand.resolve("Kopie 1 " + marke + ".txt"), ablage.resolve("Eingang/Wieder " + marke + ".txt"));
        assertThat(warteAufDatei("ablage_id is not null and not duplikat", "Intern/Wieder " + marke + ".txt"))
                .isNotEqualTo(neues);
    }

    @Test
    void zurueckgeholtFindetDieDurchsichtAuchDieAnderenOrteWieder() throws Exception {
        String name = "Alt " + marke + ".txt";
        Path datei = Files.writeString(bestand.resolve(name), "Bestand " + marke);
        UUID dokument = warteAufDatei("quelle_id is not null", name);
        long nummer = daten.nummer(dokument);
        rufe(erika, delete("/api/dokumente/" + nummer), null, 204);
        Files.copy(datei, bestand.resolve("Kopie " + marke + ".txt"));
        warteBis(() -> vermerkte("Kopie " + marke + ".txt") == 1);

        rufe(erika, post("/api/papierkorb/" + nummer + "/wiederherstellung"), null, 204);

        assertThat(warteAufDatei("quelle_id is not null", "Kopie " + marke + ".txt"))
                .isEqualTo(dokument);
    }

    /** Sonst bliebe unauffindbar, was jemand noch einmal scannt. */
    @Test
    void nochEinmalImEingangWirdEsEinNeuesDokument() throws Exception {
        UUID dokument = imArchiv("Vertrag über " + marke);
        String inhalt = Files.readString(ablage.resolve(pfad(dokument)));
        rufe(erika, delete("/api/dokumente/" + daten.nummer(dokument)), null, 204);

        Files.writeString(ablage.resolve("Eingang/Noch einmal " + marke + ".txt"), inhalt);

        UUID neues = warteAufDatei("ablage_id is not null and not duplikat", "Intern/Noch einmal " + marke + ".txt");
        assertThat(neues).isNotEqualTo(dokument);
        loescheEndgueltig(dokument);
        assertThat(ablage.resolve("Intern/Noch einmal " + marke + ".txt")).hasContent(inhalt);
        rufe(erika, get("/api/dokumente/" + daten.nummer(neues)), null, 200);
    }

    /** Ein Dokument mit Text und Datei im offenen Archiv, das allen gehört. */
    private UUID imArchiv(String titel) throws Exception {
        Files.writeString(ablage.resolve("Eingang/" + titel + ".txt"), titel + "\nDie Laufzeit endet im Mai.");
        UUID dokument = warteAufDatei("ablage_id is not null", "Intern/" + titel + ".txt");
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            zuordnungen.ordneZu(
                    dokument,
                    new Vorschlag(
                            "Rechnung",
                            "Firma " + titel,
                            LocalDate.of(2025, 3, 1),
                            null,
                            titel,
                            new Ziel(
                                    null,
                                    jdbc.sql("select id from kategorie where name = 'Versicherung'")
                                            .query(UUID.class)
                                            .single()),
                            List.of(),
                            false,
                            false,
                            List.of()));
            return true;
        }));
        warteBis(() -> pfad(dokument).startsWith("Archiv/"));
        warteBis(() -> anzahl("select count(*) from abschnitt where dokument_id = ?", dokument) > 0);
        return dokument;
    }

    /** Schreibt den Titel des Dokuments an alle Stellen, an die er mit der Zeit kommen kann. */
    private void verteileUeberall(UUID dokument) throws Exception {
        long nummer = daten.nummer(dokument);
        String titel = json.readTree(rufe(erika, get("/api/dokumente/" + nummer), null, 200))
                .get("dokument")
                .get("titel")
                .asString();
        rufe(erika, put("/api/dokumente/" + nummer + "/angaben"), Map.of("titel", titel + " neu"), 204);
        gespraech(erika, dokument, "Der Vertrag heißt " + titel);
        UUID antwort = neu("""
                insert into nachricht (gespraech_id, rolle, text, zustand, auftrag)
                values (?, 'wuehlmaus', jsonb_build_object('schluessel', ?::text)::text, 'fertig', true) returning id
                """, neuesGespraech(erika), titel);
        aendere(
                "insert into nachricht_dokument (nachricht_id, nr, dokument_id, seite) values (?, 1, ?, 1)",
                antwort,
                dokument);
        aendere("""
                insert into aktion (person_id, nachricht_id, art, angaben, vorschau, dokumente, gueltig_bis)
                values (?, ?, 'titel_aendern', jsonb_build_object('dokument', ?::text, 'alt', ?::text),
                        jsonb_build_object('titel', ?::text), array[?::uuid], now())
                """, erika, antwort, dokument, titel, titel, dokument);
        UUID hochladung = neu("""
                insert into hochladung (person_id, stapel, name, kennung, groesse, zustand)
                values (?, gen_random_uuid(), ?, ?, 1, 'fertig') returning id
                """, erika, titel, titel);
        aendere(
                "insert into hochladung_datei (hochladung_id, nr, name, dokument_id, ergebnis) values (?, 0, ?, ?, 'neu')",
                hochladung,
                titel,
                dokument);
        aendere("""
                insert into auftrag (art, angaben, vorrang, braucht_llm, fruehestens_am, zustand, beendet_am, letzter_fehler)
                select 'datei_aufnehmen', '{}', 1, false, now(), 'gescheitert', now(), 'NoSuchFileException: ' || pfad
                  from datei where dokument_id = ?
                """, dokument);
        aendere("""
                insert into einordnungsregel (absender_id, wirkung, kategorie_id, dokument_id)
                select absender_id, 'kategorie', kategorie_id, id from dokument where id = ?
                """, dokument);
        aendere("""
                insert into fakt (dokument_id, seite, anfang, ende, art, bezeichnung, wert, vergleichswert, pruefung)
                values (?, 1, 0, 5, 'sonstiges', 'Name', ?, ?, 'text')
                """, dokument, titel, titel);
        aendere("insert into bescheid_bereitstellung (dokument_id, tag) values (?, '2026-01-02')", dokument);
        aendere("""
                insert into vertragsdokument (dokument_id, zuordnung, angaben, angaben_am)
                values (?, 'eigener', jsonb_build_object('name', ?::text), '2026-01-02')
                """, dokument, titel);
        aendere("""
                insert into kontoexport (dokument_id, art, konto, kopf, zeilen)
                values (?, 'csv', '', ?::text, jsonb_build_array(jsonb_build_array(?::text, 'Betrag'),
                                                                 jsonb_build_array('01.11.2026', '-1,00')))
                """, dokument, titel, titel);
        aendere("""
                insert into buchung (dokument_id, nr, vorgang, konto, tag, betrag, waehrung, name, iban, zweck, referenz)
                values (?, 1, ?, '', '2026-11-01', -1, 'EUR', ?, '', ?, '')
                """, dokument, dokument, titel, titel);
        aendere("insert into zahlungszuordnung (dokument_id, vorgang, passt) values (?, ?, true)", dokument, dokument);
        aendere("""
                insert into zahlungsangabe (dokument_id, empfaenger, iban, betrag, zweck)
                values (?, ?, 'DE02120300000000202051', 1, ?)
                """, dokument, titel, titel);
        aendere("""
                insert into stammdatum_abgelehnt (person_id, art, vergleichswert, dokument_id)
                values (?, 'anschrift', ?, ?)
                """, erika, titel, dokument);
        aendere("insert into erwartung (dokument_id, wunsch, rhythmus) values (?, 'erinnern', 'monat')", dokument);
        aendere("insert into steuerbeleg (dokument_id, wunsch, betrag) values (?, 'aufnehmen', 1)", dokument);
        aendere("insert into kauf (dokument_id, wunsch, name) values (?, 'aufnehmen', ?)", dokument, titel);
        aendere(
                "insert into kaufunterlage (kauf_id, dokument_id, passt) select id, ?, true from dokument where id <> ?",
                dokument,
                dokument);
        Zugriff.alsPerson(erika, () -> {
            jdbc.sql("insert into notfallmappe (person_id) values (?) on conflict do nothing")
                    .param(erika)
                    .update();
            return jdbc.sql("insert into notfalleintrag (person_id, dokument_id, wunsch) values (?, ?, 'aufnehmen')")
                    .params(erika, dokument)
                    .update();
        });
        aendere("""
                insert into formular (dokument_id, sha256, gesperrt, unvollstaendig, text, zugeordnet, zugeordnet_am)
                values (?, sha256('x'), false, false, ?, true, now())
                """, dokument, titel);
        aendere("""
                insert into formularfeld (dokument_id, nr, seite, art, beschriftung) values (?, 1, 1, 'text', ?)
                """, dokument, titel);
        aendere("""
                insert into formulareintrag (dokument_id, person_id, sha256, nr, wert) values (?, ?, sha256('x'), 1, ?)
                """, dokument, erika, titel);
        aendere("""
                insert into formularstelle (dokument_id, person_id, sha256, nr, seite, lage)
                values (?, ?, sha256('x'), 1, 1, '{0,0,1000,1000}')
                """, dokument, erika);
        aendere("""
                insert into formular_erledigt (dokument_id, sha256, person_id) values (?, sha256('x'), ?)
                """, dokument, erika);
        aendere("""
                insert into schreibeneintrag (dokument_id, person_id, art, feld, wert) values (?, ?, 'kuendigung', 'TEXT', ?)
                """, dokument, erika, titel);
        String fassung = "Archiv/" + titel + " ausgefüllt.pdf";
        Files.createDirectories(ablage.resolve("Archiv"));
        Files.writeString(ablage.resolve(fassung), titel);
        aendere("""
                insert into datei (dokument_id, ablage_id, pfad, sha256, groesse, mime, fassung_am, fassung_von)
                select ?, id, ?, sha256(convert_to(?, 'UTF8')), 1, 'application/pdf', now(), ? from ablage
                """, dokument, fassung, titel, erika);
        aendere("insert into frist_erledigt (dokument_id, art, gelesen) values (?, 'sonstige', ?)", dokument, titel);
        aendere("""
                insert into original (dokument_id, zustand, entliehen_an, entliehen_seit)
                values (?, 'entliehen', ?, current_date) on conflict (dokument_id) do nothing
                """, dokument, titel);
        UUID postfach = neu("""
                insert into quelle (art, name, besitz, person_id) values ('postfach', gen_random_uuid(), 'person', ?)
                returning id
                """, erika);
        aendere("""
                insert into postfach (id, rechner, port, verschluesselung, benutzer, nur_fuer_mich)
                values (?, 'x', 993, 'tls', 'x', false)
                """, postfach);
        String nachricht = "Intern/Nachrichten/ab/" + dokument + ".eml";
        Files.createDirectories(ablage.resolve("Intern/Nachrichten/ab"));
        Files.writeString(ablage.resolve(nachricht), "Betreff: " + titel);
        UUID email = neu("""
                insert into email (postfach_id, schluessel, ergebnis, person_id, nur_fuer_mich, absender, adresse, betreff,
                                   nachricht_id, gesendet_am, pfad, sha256, groesse)
                values (?, 'x', 'aufgenommen', ?, false, ?, ?, ?, ?, now(), ?, sha256(convert_to(?, 'UTF8')), 1)
                returning id
                """, postfach, erika, titel, titel, titel, titel, nachricht, titel);
        aendere("insert into email_dokument (email_id, dokument_id) values (?, ?)", email, dokument);
        aendere(
                "insert into email_inhalt (email_id, nachricht_id, verweise, antwort_an, text) values (?, ?, array[?], ?, ?)",
                email,
                titel,
                titel,
                titel,
                titel);
        String verschickt = "Intern/Verschickt/" + dokument + ".eml";
        Files.createDirectories(ablage.resolve("Intern/Verschickt"));
        Files.writeString(ablage.resolve(verschickt), "Anhang: " + titel);
        UUID karte = neu("""
                insert into versandkarte (person_id, postfach_id, empfaenger, betreff, text)
                values (?, ?, 'x@example.org', ?, ?) returning id
                """, erika, postfach, titel, titel);
        aendere("""
                insert into versandanhang (karte_id, dokument_id, nr, name, sha256, groesse)
                values (?, ?, 1, ?, sha256('x'), 1)
                """, karte, dokument, titel);
        aendere("""
                insert into sendung (id, karte_id, person_id, pruefwert, nachricht_id, zustand, pfad, sha256, groesse)
                values (gen_random_uuid(), ?, ?, 'x', gen_random_uuid()::text, 'gesendet', ?, sha256('x'), 1)
                """, karte, erika, verschickt);
    }

    private UUID neuesGespraech(UUID person) {
        return neu("insert into gespraech (person_id, titel) values (?, 'Frage') returning id", person);
    }

    /** Mit einer Antwort aus diesem Dokument. */
    private UUID gespraech(UUID person, UUID dokument, String text) {
        UUID gespraech = neuesGespraech(person);
        UUID antwort = neu("""
                insert into nachricht (gespraech_id, rolle, text, zustand, beleglage)
                values (?, 'wuehlmaus', ?, 'fertig', 'belegt') returning id
                """, gespraech, text);
        aendere("insert into nachricht_beleg (nachricht_id, dokument_id) values (?, ?)", antwort, dokument);
        aendere(
                "insert into nachricht_dokument (nachricht_id, nr, dokument_id, seite) values (?, 1, ?, 1)",
                antwort,
                dokument);
        return gespraech;
    }

    /** Am Zeilenschutz vorbei. Gespräche darf sonst nur die Person selbst schreiben. */
    private JdbcClient ohneRechte() {
        return JdbcClient.create(
                new DriverManagerDataSource(datenbank.getJdbcUrl(), datenbank.getUsername(), datenbank.getPassword()));
    }

    private UUID neu(String befehl, Object... werte) {
        return ohneRechte().sql(befehl).params(werte).query(UUID.class).single();
    }

    private void aendere(String befehl, Object... werte) {
        ohneRechte().sql(befehl).params(werte).update();
    }

    private void loescheEndgueltig(UUID dokument) throws Exception {
        long nummer = daten.nummer(dokument);
        if (papierkorb(erika).stream().noneMatch(eintrag -> eintrag.nummer() == nummer)) {
            rufe(erika, delete("/api/dokumente/" + nummer), null, 204);
        }
        rufe(erika, delete("/api/papierkorb/" + nummer), null, 204);
        warteBisWeg(dokument);
    }

    private void leere() {
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            leerung.fuehreAus(new Auftrag(UUID.randomUUID(), Papierkorbleerung.NAME, Map.of(), 1))
                    .speichere();
            return true;
        }));
    }

    /** Sieht in jede Zeile jeder Tabelle, am Zeilenschutz vorbei. */
    private List<String> tabellenMit(String text) {
        return ohneRechte()
                .sql(
                        "select relname from pg_class where relnamespace = 'public'::regnamespace and relkind = 'r' order by 1")
                .query(String.class)
                .list()
                .stream()
                .filter(tabelle -> ohneRechte()
                        .sql("select exists (select from \"" + tabelle
                                + "\" t where strpos(lower(t::text), lower(?)) > 0)")
                        .param(text)
                        .query(Boolean.class)
                        .single())
                .toList();
    }

    /** Dateien in der eigenen Ablage, in deren Namen oder Inhalt der Text steht. */
    private static List<Path> dateienMit(String text) throws IOException {
        try (Stream<Path> dateien = Files.walk(ablage)) {
            return dateien.filter(Files::isRegularFile)
                    .filter(datei -> {
                        try {
                            return datei.toString().contains(text)
                                    || Files.readString(datei, StandardCharsets.UTF_8)
                                            .contains(text);
                        } catch (IOException e) {
                            return false;
                        }
                    })
                    .toList();
        }
    }

    private long vermerkte(String pfad) {
        return anzahl("select count(*) from geloeschte_datei where pfad = sha256(convert_to(?, 'UTF8'))", pfad);
    }

    private UUID warteAufDatei(String bedingung, String pfad) throws Exception {
        String abfrage = "select dokument_id from datei f join dokument d on d.id = f.dokument_id"
                + " where d.geloescht_am is null and " + bedingung + " and pfad = ?";
        warteBis(() -> anzahl("select count(*) from (" + abfrage + ")", pfad) == 1);
        return daten.neu(abfrage, pfad);
    }

    private void warteBisWeg(UUID dokument) throws Exception {
        warteBis(() -> anzahl("select count(*) from dokument where id = ?", dokument) == 0);
        warteBis(() -> anzahl(
                        "select count(*) from auftrag where zustand in ('bereit', 'laeuft') and angaben ->> 'dokument' = ?",
                        dokument.toString())
                == 0);
    }

    private long anzahl(String abfrage, Object wert) {
        return Zugriff.alsDienst(
                () -> jdbc.sql(abfrage).param(wert).query(Long.class).single());
    }

    private String pfad(UUID dokument) {
        return Zugriff.alsDienst(() -> jdbc.sql("select pfad from datei where dokument_id = ? and fassung_am is null")
                .param(dokument)
                .query(String.class)
                .single());
    }

    private boolean loeschbar(UUID ich, long nummer) throws Exception {
        return json.readTree(rufe(ich, get("/api/dokumente/" + nummer), null, 200))
                .get("loeschbar")
                .asBoolean();
    }

    private List<Geloeschtes> papierkorb(UUID ich) throws Exception {
        return List.of(json.readValue(rufe(ich, get("/api/papierkorb"), null, 200), Geloeschtes[].class));
    }

    private Geloeschtes eintrag(UUID ich, long nummer) throws Exception {
        return papierkorb(ich).stream()
                .filter(eintrag -> eintrag.nummer() == nummer)
                .findFirst()
                .orElseThrow();
    }

    private boolean findet(UUID ich, String frage, long nummer) throws Exception {
        for (var treffer : json.readTree(rufe(ich, get("/api/suche?alle=true&frage=" + frage), null, 200))
                .get("treffer")) {
            if (treffer.get("dokument").get("nummer").asLong() == nummer) {
                return true;
            }
        }
        return false;
    }

    private String rufe(UUID ich, MockHttpServletRequestBuilder anfrage, @Nullable Object inhalt, int status)
            throws Exception {
        if (inhalt != null) {
            anfrage.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(inhalt));
        }
        return mockMvc.perform(
                        anfrage.with(angemeldet(ich, Person.Rolle.NUTZER)).with(csrf()))
                .andExpect(status().is(status))
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
    }

    @FunctionalInterface
    private interface Bedingung {
        boolean gilt() throws Exception;
    }

    private static void warteBis(Bedingung bedingung) throws Exception {
        long ende = System.nanoTime() + 30_000_000_000L;
        while (!bedingung.gilt()) {
            assertThat(System.nanoTime()).as("Wartezeit").isLessThan(ende);
            Thread.sleep(50);
        }
    }
}
