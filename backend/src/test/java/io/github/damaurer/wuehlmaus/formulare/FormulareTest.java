package io.github.damaurer.wuehlmaus.formulare;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.modelle.Llm;
import io.github.damaurer.wuehlmaus.modelle.LlmAttrappe;
import io.github.damaurer.wuehlmaus.personen.Person.Rolle;
import io.github.damaurer.wuehlmaus.texte.Testformulare;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Vom Einlesen eines Formulars bis zur gefüllten Kopie. */
@SpringBootTest(
        properties = {
            "wuehlmaus.bestand.takt=100ms",
            "wuehlmaus.bestand.durchsicht=500ms",
            "wuehlmaus.bestand.ruhe=200ms",
            "wuehlmaus.auftraege.nachfrage=50ms",
            "wuehlmaus.llm.nachsehen=200ms"
        })
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class FormulareTest {

    private static final String IBAN = "DE02 1203 0000 0000 2020 51";

    @TempDir
    private static Path bestand;

    @TempDir
    private Path ordner;

    @DynamicPropertySource
    static void ordner(DynamicPropertyRegistry angaben) {
        angaben.add("wuehlmaus.bestand.ordner", bestand::toString);
    }

    @Autowired
    private MockMvcTester mockMvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper json;

    @Autowired
    private Llm llm;

    private Testdokumente daten;
    private LlmAttrappe server;
    private UUID jonas;
    private UUID mira;

    private record Feld(
            String beschriftung,
            @Nullable String wert,
            @Nullable String quelle,
            @Nullable String grund) {}

    @BeforeEach
    void legeAn() throws Exception {
        daten = new Testdokumente(jdbc);
        jonas = daten.person("Jonas Beispiel");
        mira = daten.person("Mira Beispiel");
        // Ohne Verwalter liest die App den Bestand nicht ein.
        daten.aendere("""
                insert into person (anmeldename, name, passwort_hash, rolle)
                values ('erika', 'Erika', 'hash', 'verwalter') on conflict do nothing
                """);
        server = new LlmAttrappe();
        assertThat(mockMvc.put()
                        .uri("/api/llm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"adresse\": \"" + server.adresse()
                                + "\", \"modell\": \"probe\", \"ausserhalbBestaetigt\": false}")
                        .with(angemeldet(jonas, Rolle.VERWALTER))
                        .with(csrf()))
                .hasStatus2xxSuccessful();
        warteBis(llm::bereit);
        trageEin(jonas, "IBAN", IBAN);
        trageEin(jonas, "GEBURTSDATUM", "14.03.1986");
    }

    @AfterEach
    void beende() {
        server.close();
    }

    /** „Kein Wert ohne Herkunft“ und „Ungeprüfte Werte aus Scans sind im Formular gekennzeichnet“ */
    @Test
    void fuelltEinePdfDateiMitDenAngabenDesBetroffenen() throws Exception {
        long nummer = lies(Testformulare.pdf(ordner));
        gehoert(nummer, jonas);
        long scan = scan(jonas);
        daten.aendere("""
                insert into fakt (dokument_id, seite, anfang, ende, art, wert, vergleichswert, pruefung, fremd)
                select id, 1, 0, 1, 'frist', '01.02.2099', '2099-02-01', 'text', true from dokument where nummer = ?
                """, nummer);

        JsonNode ansicht = ansicht(jonas, nummer, "");
        assertThat(ansicht.path("lage").asString()).isEqualTo("BEREIT");
        assertThat(ansicht.path("fuerMich").asBoolean()).isTrue();
        assertThat(ansicht.path("betroffene").get(0).asString()).isEqualTo("Jonas Beispiel");
        assertThat(ansicht.path("frist").asString()).isEqualTo("2099-02-01");
        assertThat(felder(ansicht))
                .extracting(Feld::beschriftung, Feld::wert, Feld::quelle, Feld::grund)
                .containsExactly(
                        tuple("Name", "Beispiel", "KONTO", null),
                        tuple("Vorname", "Jonas", "KONTO", null),
                        tuple("Straße, Hausnummer", "Ahornweg 7", "DOKUMENT", null),
                        tuple("PLZ", "00815", "DOKUMENT", null),
                        tuple("Wohnort", "Musterhausen", "DOKUMENT", null),
                        tuple("Geburtsdatum der antragstellenden Person", "14.03.1986", "ANGABE", null),
                        tuple("Name, Vorname", null, null, "UNBEKANNT"),
                        tuple("Geburtsdatum", null, null, "UNBEKANNT"),
                        tuple("IBAN", IBAN, "ANGABE", null),
                        tuple("Besuchte Einrichtung", null, null, "UNBEKANNT"),
                        tuple("Ich beziehe bereits Leistungen.", null, null, "ENTSCHEIDUNG"),
                        tuple("Familienstand", null, null, "ENTSCHEIDUNG"),
                        tuple("Ort, Datum", null, null, "UNBEKANNT"),
                        tuple("Unterschrift", null, null, "UNTERSCHRIFT"));
        JsonNode strasse = ansicht.path("felder").get(2).path("wert");
        assertThat(strasse.path("pruefen").asBoolean()).isTrue();
        assertThat(strasse.path("fakt").path("dokument").asLong()).isEqualTo(scan);
        assertThat(ansicht.path("felder").get(0).path("wert").path("pruefen").asBoolean())
                .isFalse();

        byte[] original = Files.readAllBytes(bestand.resolve(datei(nummer)));
        MockHttpServletResponse kopie = hole(jonas, nummer, "/datei");
        assertThat(kopie.getStatus()).isEqualTo(200);
        assertThat(URLDecoder.decode(kopie.getHeader("Content-Disposition"), StandardCharsets.UTF_8))
                .contains("attachment", " ausgefüllt.pdf");
        try (PDDocument pdf = Loader.loadPDF(kopie.getContentAsByteArray())) {
            var formular = pdf.getDocumentCatalog().getAcroForm();
            assertThat(formular.getField("Text1").getValueAsString()).isEqualTo("Beispiel");
            assertThat(formular.getField("Text9").getValueAsString()).isEqualTo(IBAN);
            assertThat(formular.getField("Text3")
                            .getWidgets()
                            .getFirst()
                            .getAppearanceCharacteristics()
                            .getBackground())
                    .isNotNull();
            assertThat(formular.getField("Text7").getValueAsString()).isEmpty();
            assertThat(formular.getField("Text1").isReadOnly()).isFalse();
        }
        assertThat(bestand.resolve(datei(nummer))).hasBinaryContent(original);

        // Dem LLM genügt, was auf dem leeren Formular steht. Gefragt ist es nur nach Feldern, die infrage kommen.
        assertThat(server.formularanfragen).isNotEmpty();
        assertThat(server.formularanfragen.toString())
                .doesNotContain("Ahornweg", "Jonas", IBAN, "Feld 11: Besuchte Einrichtung:\\\"");
    }

    @Test
    void werEsAnsiehtBekommtNieDieAngabenAnderer() throws Exception {
        long nummer = lies(Testformulare.word(ordner));
        gehoert(nummer, jonas);
        for (Rolle rolle : Rolle.values()) {
            JsonNode ansicht = json.readTree(mockMvc.get()
                    .uri("/api/dokumente/" + nummer + "/formular")
                    .with(angemeldet(mira, rolle))
                    .exchange()
                    .getResponse()
                    .getContentAsByteArray());
            assertThat(ansicht.path("fuerMich").asBoolean()).isFalse();
            assertThat(ansicht.path("betroffene").get(0).asString()).isEqualTo("Jonas Beispiel");
            assertThat(ansicht.path("felder")).isEmpty();
        }
        assertThat(hole(mira, nummer, "/datei").getStatus()).isEqualTo(404);

        // Will sie es trotzdem ausfüllen, dann mit ihren.
        assertThat(felder(ansicht(mira, nummer, "?trotzdem=true")))
                .extracting(Feld::beschriftung, Feld::wert, Feld::grund)
                .contains(tuple("Vorname", "Mira", null), tuple("Anschrift", null, "FEHLT"));
        assertThat(hole(mira, nummer, "/datei?trotzdem=true").getStatus()).isEqualTo(200);

        // Gehört es niemandem, sind alle verantwortlich.
        daten.aendere(
                "delete from dokument_besitzer where dokument_id = (select id from dokument where nummer = ?)", nummer);
        assertThat(ansicht(mira, nummer, "").path("fuerMich").asBoolean()).isTrue();
        assertThat(ansicht(jonas, nummer, "").path("fuerMich").asBoolean()).isTrue();
    }

    @Test
    void ohneLlmWartetEsUndAndereDokumenteSindKeine() throws Exception {
        int anschluss = server.port();
        server.close();
        warteBis(() -> !llm.bereit());
        long nummer = aufgenommen(Testformulare.word(ordner));
        warteBis(() -> ansicht(jonas, nummer, "").path("lage").asString().equals("WARTET"));
        assertThat(ansicht(jonas, nummer, "").path("llmFehlt").asBoolean()).isTrue();
        assertThat(hole(jonas, nummer, "/datei").getStatus()).isEqualTo(404);
        server = new LlmAttrappe(anschluss);
        server.fremdeFelder = Set.of("IBAN");
        gehoert(nummer, jonas);
        warteBis(() -> ansicht(jonas, nummer, "").path("lage").asString().equals("BEREIT"));
        // Was laut LLM jemand anderen betrifft, bleibt leer.
        assertThat(felder(ansicht(jonas, nummer, "")))
                .extracting(Feld::beschriftung, Feld::grund)
                .contains(tuple("IBAN", "UNBEKANNT"), tuple("Steuer-ID", "FEHLT"));

        long brief = aufgenommen(Files.writeString(ordner.resolve("brief.txt"), "Kein Formular"));
        assertThat(ansicht(jonas, brief, "").path("lage").asString()).isEqualTo("KEINES");
        assertThat(hole(jonas, brief, "/datei").getStatus()).isEqualTo(404);
    }

    @Test
    void nurWasEindeutigZumAbsenderGehoertStehtBeiNummernVonKunden() throws Exception {
        Path datei = Files.write(
                ordner.resolve("zaehler.pdf"), Testformulare.zeilen("Name", "Ihre Kundennummer", "Zählerstand"));
        long nummer = lies(datei);
        gehoert(nummer, jonas);
        String stadtwerke = "Stadtwerke " + UUID.randomUUID();
        kundennummer(stadtwerke, "K-4711");
        kundennummer("Sportverein " + UUID.randomUUID(), "S-99");
        assertThat(felder(ansicht(jonas, nummer, "")).get(1).grund()).isEqualTo("FEHLT");

        absender(nummer, stadtwerke);
        assertThat(felder(ansicht(jonas, nummer, "")))
                .extracting(Feld::beschriftung, Feld::wert, Feld::quelle)
                .containsExactly(
                        tuple("Name", "Jonas Beispiel", "KONTO"),
                        tuple("Ihre Kundennummer", "K-4711", "DOKUMENT"),
                        tuple("Zählerstand", null, null));
    }

    private void kundennummer(String absender, String wert) {
        long nummer = scan(jonas);
        absender(nummer, absender);
        daten.aendere("""
                insert into fakt (dokument_id, seite, anfang, ende, art, bezeichnung, wert, vergleichswert, pruefung, fremd)
                select id, 1, 2, 3, 'nummer', 'Kunden-Nr.', ?, ?, 'text', false from dokument where nummer = ?
                """, wert, wert.replace("-", ""), nummer);
    }

    private void absender(long nummer, String name) {
        daten.aendere("insert into absender (name) values (?) on conflict do nothing", name);
        daten.aendere(
                "update dokument set absender_id = (select id from absender where name = ?) where nummer = ?",
                name,
                nummer);
    }

    /** Ein eingescannter Brief an diese Person mit ihrer Anschrift, die noch niemand geprüft hat. */
    private long scan(UUID an) {
        UUID dokument = daten.dokument(daten.ordner(null), null);
        daten.aendere("update dokument set datum = ? where id = ?", LocalDate.of(2026, 5, 4), dokument);
        daten.aendere("insert into dokument_besitzer (dokument_id, person_id) values (?, ?)", dokument, an);
        daten.aendere(
                "insert into seite (dokument_id, nr, text, gewinnung) values (?, 1, 'x', 'texterkennung')", dokument);
        daten.aendere("""
                insert into fakt (dokument_id, seite, anfang, ende, art, wert, vergleichswert, pruefung, fremd, person_id)
                values (?, 1, 0, 1, 'anschrift', 'Ahornweg 7, 00815 Musterhausen', 'AHORNWEG700815MUSTERHAUSEN', 'offen',
                        false, ?)
                """, dokument, an);
        return daten.nummer(dokument);
    }

    private void gehoert(long nummer, UUID person) {
        daten.aendere(
                "delete from dokument_besitzer where dokument_id = (select id from dokument where nummer = ?)", nummer);
        daten.aendere(
                "insert into dokument_besitzer (dokument_id, person_id) select id, ? from dokument where nummer = ?",
                person,
                nummer);
    }

    private void trageEin(UUID ich, String art, String wert) {
        assertThat(mockMvc.post()
                        .uri("/api/stammdaten")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("art", art, "wert", wert)))
                        .with(angemeldet(ich, Rolle.NUTZER))
                        .with(csrf()))
                .hasStatus2xxSuccessful();
    }

    /** Wartet, bis die Felder zugeordnet sind. */
    private long lies(Path datei) throws Exception {
        long nummer = aufgenommen(datei);
        warteBis(() -> ansicht(jonas, nummer, "").path("lage").asString().equals("BEREIT"));
        return nummer;
    }

    private long aufgenommen(Path datei) throws Exception {
        String name = UUID.randomUUID() + "-" + datei.getFileName();
        Files.copy(datei, bestand.resolve(name));
        warteBis(() -> Zugriff.alsDienst(
                () -> jdbc.sql("""
                        select exists (select from datei f join textstand t on t.dokument_id = f.dokument_id
                                        where f.pfad = ?)
                        """).param(name).query(Boolean.class).single()));
        // Ohne Ordner sieht es nur, von wem es kommt.
        return Zugriff.alsDienst(() ->
                jdbc.sql("""
                        update dokument set ordner_id = ? where id = (select dokument_id from datei where pfad = ?)
                        returning nummer
                        """).params(daten.ordner(null), name).query(Long.class).single());
    }

    private String datei(long nummer) {
        return Zugriff.alsDienst(
                () -> jdbc.sql("select f.pfad from dokument d join datei f on f.dokument_id = d.id where nummer = ?")
                        .param(nummer)
                        .query(String.class)
                        .single());
    }

    private JsonNode ansicht(UUID ich, long nummer, String angaben) {
        MockHttpServletResponse antwort = hole(ich, nummer, angaben);
        assertThat(antwort.getStatus()).isEqualTo(200);
        return json.readTree(antwort.getContentAsByteArray());
    }

    private MockHttpServletResponse hole(UUID ich, long nummer, String rest) {
        return mockMvc.get()
                .uri("/api/dokumente/" + nummer + "/formular" + rest)
                .with(angemeldet(ich, Rolle.NUTZER))
                .exchange()
                .getResponse();
    }

    private static List<Feld> felder(JsonNode ansicht) {
        return ansicht.path("felder")
                .valueStream()
                .map(feld -> new Feld(
                        feld.path("beschriftung").asString(),
                        feld.path("wert").path("wert").asString(null),
                        feld.path("wert").path("quelle").asString(null),
                        feld.path("grund").asString(null)))
                .toList();
    }

    private static void warteBis(BooleanSupplier fertig) throws InterruptedException {
        long ende = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (!fertig.getAsBoolean()) {
            assertThat(System.nanoTime()).as("Das dauert zu lange").isLessThan(ende);
            Thread.sleep(50);
        }
    }
}
