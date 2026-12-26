package io.github.damaurer.wuehlmaus.formulare;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.auftraege.NeuerAuftrag;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.modelle.Llm;
import io.github.damaurer.wuehlmaus.modelle.LlmAttrappe;
import io.github.damaurer.wuehlmaus.neuigkeiten.Neuigkeitenquelle;
import io.github.damaurer.wuehlmaus.neuigkeiten.Neuigkeitenquelle.Meldung;
import io.github.damaurer.wuehlmaus.personen.Person.Rolle;
import io.github.damaurer.wuehlmaus.texte.Testformulare;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
    private static Path ablage;

    @TempDir
    private Path ordner;

    @DynamicPropertySource
    static void ordner(DynamicPropertyRegistry angaben) {
        angaben.add("wuehlmaus.bestand.ordner", bestand::toString);
        angaben.add("wuehlmaus.ablage", ablage::toString);
    }

    @Autowired
    private MockMvcTester mockMvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper json;

    @Autowired
    private Llm llm;

    @Autowired
    private Auftraege auftraege;

    @Autowired
    private NeueFormulare neue;

    @Autowired
    private DringendeFormulare dringende;

    @Autowired
    private OffeneFormulare offene;

    @Autowired
    private Clock uhr;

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
                        tuple("Aktenzeichen", "BZ 4711", "ORIGINAL", null),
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

    /** „Von der Person geänderte Felder überschreibt Wühlmaus nie“ */
    @Test
    void wasDiePersonEintraegtBleibt() throws Exception {
        long nummer = lies(Testformulare.pdf(ordner));
        gehoert(nummer, jonas);
        aendere(nummer, 10, "DE12 5001 0517 0648 4898 90", 204);
        aendere(nummer, 1, "", 204);
        aendere(nummer, 12, "ja", 204);
        aendere(nummer, 13, "verheiratet", 204);
        aendere(nummer, 7, "BZ 4712", 204);
        aendere(nummer, 15, "Jonas", 400);
        aendere(nummer, 13, "verwitwet", 400);
        aendere(nummer, 4, "123456", 400);
        aendere(nummer, 99, "x", 404);
        String stand = ansicht(jonas, nummer, "").path("stand").asString();

        // Weder eine neue Angabe noch erneutes Lesen ändern daran etwas.
        trageEin(jonas, "IBAN", "DE75 5121 0800 1245 1261 99");
        liesErneut(nummer);
        JsonNode ansicht = ansicht(jonas, nummer, "");
        List<Feld> felder = felder(ansicht);
        assertThat(felder.get(9)).isEqualTo(new Feld("IBAN", "DE12 5001 0517 0648 4898 90", "SELBST", null));
        assertThat(felder.get(0)).isEqualTo(new Feld("Name", null, null, "GELEERT"));
        assertThat(felder.get(11).wert()).isEqualTo("x");
        assertThat(felder.get(12).wert()).isEqualTo("verheiratet");
        assertThat(felder.get(6)).isEqualTo(new Feld("Aktenzeichen", "BZ 4712", "SELBST", null));
        JsonNode iban = ansicht.path("felder").get(9);
        assertThat(iban.path("geaendert").asBoolean()).isTrue();
        assertThat(iban.path("vorschlag").path("wert").asString()).isEqualTo("DE75 5121 0800 1245 1261 99");
        assertThat(iban.path("andere")
                        .valueStream()
                        .map(eine -> eine.path("wert").asString()))
                .containsExactly(IBAN);
        assertThat(ansicht.path("felder").get(12).path("optionen").size()).isEqualTo(3);
        assertThat(ansicht.path("felder").get(9).path("lage").size()).isEqualTo(4);
        assertThat(ansicht.path("stand").asString()).isEqualTo(stand);

        try (PDDocument pdf = Loader.loadPDF(hole(jonas, nummer, "/datei").getContentAsByteArray())) {
            var formular = pdf.getDocumentCatalog().getAcroForm();
            assertThat(formular.getField("Text9").getValueAsString()).isEqualTo("DE12 5001 0517 0648 4898 90");
            assertThat(formular.getField("Text1").getValueAsString()).isEmpty();
            assertThat(formular.getField("aktenzeichen").getValueAsString()).isEqualTo("BZ 4712");
        }

        // Andere erfahren nichts davon.
        assertThat(felder(ansicht(mira, nummer, "?trotzdem=true")).get(9))
                .isEqualTo(new Feld("IBAN", null, null, "FEHLT"));

        aendere(nummer, 10, null, 204);
        assertThat(ansicht(jonas, nummer, "").path("stand").asString()).isNotEqualTo(stand);
        assertThat(felder(ansicht(jonas, nummer, "")).get(9).quelle()).isEqualTo("ANGABE");
    }

    /** „Die fertige Fassung liegt beim Original“ */
    @Test
    void dieFertigeFassungLiegtBeimOriginal() throws Exception {
        long nummer = lies(Testformulare.pdf(ordner));
        gehoert(nummer, jonas);
        byte[] original = Files.readAllBytes(bestand.resolve(datei(nummer)));
        assertThat(offene(jonas)).contains(nummer);
        assertThat(offene(mira)).doesNotContain(nummer);

        stelleFertig(jonas, nummer, true, true, 204);
        stelleFertig(jonas, nummer, true, true, 409);
        aendere(nummer, 1, "Anders", 409);
        assertThat(offene(jonas)).doesNotContain(nummer);
        JsonNode ansicht = ansicht(mira, nummer, "");
        assertThat(ansicht.path("erledigt").path("person").asString()).isEqualTo("Jonas Beispiel");
        assertThat(ansicht.path("fassungen")).hasSize(1);
        JsonNode fassung = ansicht.path("fassungen").get(0);
        assertThat(fassung.path("name").asString()).contains("ausgefüllt").endsWith(".pdf");
        assertThat(fassung.path("loeschbar").asBoolean()).isFalse();

        // Mira sieht das Original und deshalb auch die Fassung.
        String adresse = "/fassungen/" + fassung.path("id").asString();
        MockHttpServletResponse kopie = hole(mira, nummer, adresse);
        assertThat(kopie.getStatus()).isEqualTo(200);
        try (PDDocument pdf = Loader.loadPDF(kopie.getContentAsByteArray())) {
            assertThat(pdf.getDocumentCatalog().getAcroForm().getField("Text2").getValueAsString())
                    .isEqualTo("Jonas");
        }
        JsonNode einzelheiten = json.readTree(mockMvc.get()
                .uri("/api/dokumente/" + nummer)
                .with(angemeldet(mira, Rolle.NUTZER))
                .exchange()
                .getResponse()
                .getContentAsByteArray());
        assertThat(einzelheiten
                        .path("dateien")
                        .valueStream()
                        .filter(eine -> eine.path("ausgefuellt").asBoolean()))
                .hasSize(1);
        assertThat(mockMvc.get()
                        .uri("/api/dokumente/" + nummer + "/datei")
                        .with(angemeldet(mira, Rolle.NUTZER))
                        .exchange()
                        .getResponse()
                        .getContentAsByteArray())
                .isEqualTo(original);

        // Wer das Original nicht sieht, erfährt auch von der Fassung nichts.
        UUID dokument = daten.neu("select id from dokument where nummer = ?", nummer);
        daten.beschraenkeDokument(dokument, jonas);
        assertThat(hole(mira, nummer, adresse).getContentAsString())
                .isEqualTo(hole(mira, 999_999_999, adresse).getContentAsString());
        assertThat(loesche(mira, nummer, adresse)).isEqualTo(404);
        daten.aendere("update dokument set beschraenkt_selbst = false where id = ?", dokument);

        stelleFertig(jonas, nummer, false, false, 204);
        assertThat(offene(jonas)).contains(nummer);
        assertThat(ansicht(jonas, nummer, "").path("fassungen")).hasSize(1);
        assertThat(loesche(mira, nummer, adresse)).isEqualTo(404);
        assertThat(loesche(jonas, nummer, adresse)).isEqualTo(204);
        assertThat(ansicht(jonas, nummer, "").path("fassungen")).isEmpty();
        assertThat(hole(jonas, nummer, adresse).getStatus()).isEqualTo(404);
        try (var dateien = Files.walk(ablage)) {
            assertThat(dateien.filter(eine -> eine.toString().contains("ausgefüllt")))
                    .isEmpty();
        }

        // Auf Papier ausgefüllt: erledigt, ohne dass etwas abgelegt wird.
        stelleFertig(jonas, nummer, true, false, 204);
        assertThat(ansicht(jonas, nummer, "").path("fassungen")).isEmpty();
        assertThat(ansicht(jonas, nummer, "").path("erledigt").isObject()).isTrue();
    }

    @Test
    void zeigtDieSeitenDerKopie() throws Exception {
        long nummer = lies(Testformulare.pdf(ordner));
        gehoert(nummer, jonas);
        scan(jonas);
        MockHttpServletResponse bild = hole(jonas, nummer, "/seiten/1/bild");
        assertThat(bild.getStatus()).isEqualTo(200);
        assertThat(bild.getContentType()).isEqualTo("image/jpeg");
        // Gedruckt ist nichts mehr gelb.
        assertThat(hole(jonas, nummer, "/seiten/1/bild?druck=true").getContentAsByteArray())
                .isNotEqualTo(bild.getContentAsByteArray());
        assertThat(hole(jonas, nummer, "/seiten/2/bild").getStatus()).isEqualTo(404);
        assertThat(hole(mira, nummer, "/seiten/1/bild").getStatus()).isEqualTo(404);

        long word = lies(Testformulare.word(ordner));
        gehoert(word, jonas);
        assertThat(hole(jonas, word, "/seiten/1/bild").getStatus()).isEqualTo(404);
    }

    /** „Hinweis in der Zusammenfassung, nahe Fristen oben“ */
    @Test
    void neueUndDringendeStehenInDerZusammenfassung() throws Exception {
        // Was andere Tests offen ließen und niemandem gehört, wäre auch für Jonas neu.
        daten.aendere("update formular set gesperrt = true");
        long nummer = lies(Testformulare.zeilenAls(ordner, "a.pdf", "Name", "Vorname"));
        gehoert(nummer, jonas);
        assertThat(melde(neue, Instant.EPOCH))
                .hasValueSatisfying(
                        meldung -> assertThat(meldung.adresse()).isEqualTo("/dokumente/" + nummer + "/formular"));
        assertThat(melde(neue, uhr.instant().plusSeconds(5))).isEmpty();
        assertThat(melde(dringende, Instant.EPOCH)).isEmpty();

        LocalDate frist = LocalDate.now(uhr).plusDays(3);
        daten.aendere("""
                insert into fakt (dokument_id, seite, anfang, ende, art, wert, vergleichswert, pruefung, fremd)
                select id, 1, 0, 1, 'frist', to_char(?::date, 'DD.MM.YYYY'), ?, 'text', true from dokument where nummer = ?
                """, frist, frist.toString(), nummer);
        assertThat(melde(neue, Instant.EPOCH)).isEmpty();
        assertThat(melde(dringende, Instant.EPOCH)).isPresent();
        // Vor einer Woche war die Frist noch weit weg, heute früh nicht mehr.
        daten.aendere(
                "update formular set zugeordnet_am = now() - interval '60 days' where dokument_id = (select id from dokument where nummer = ?)",
                nummer);
        assertThat(melde(dringende, uhr.instant().minus(Duration.ofDays(10)))).isPresent();
        assertThat(melde(dringende, uhr.instant().minus(Duration.ofDays(1)))).isEmpty();

        long spaeter = lies(Testformulare.zeilenAls(ordner, "b.pdf", "Name", "Wohnort"));
        gehoert(spaeter, jonas);
        assertThat(Zugriff.alsPerson(jonas, () -> offene.liste(jonas, Vorfilter.von(jonas))))
                .extracting(eines -> eines.dokument().nummer())
                .containsExactly(nummer, spaeter);
        // Alte Vordrucke aus dem Bestand zählen nur mit Frist.
        daten.aendere("update dokument set altbestand = true where nummer in (?, ?)", nummer, spaeter);
        assertThat(offene(jonas)).contains(nummer).doesNotContain(spaeter);

        stelleFertig(jonas, nummer, true, false, 204);
        assertThat(melde(dringende, Instant.EPOCH)).isEmpty();
    }

    private Optional<Meldung> melde(Neuigkeitenquelle quelle, Instant seit) {
        return Zugriff.alsPerson(jonas, () -> quelle.meldung(jonas, seit));
    }

    private List<Long> offene(UUID ich) {
        return json.readTree(mockMvc.get()
                        .uri("/api/formulare")
                        .with(angemeldet(ich, Rolle.NUTZER))
                        .exchange()
                        .getResponse()
                        .getContentAsByteArray())
                .valueStream()
                .map(eines -> eines.path("dokument").path("nummer").asLong())
                .toList();
    }

    private void aendere(long nummer, int nr, @Nullable String wert, int status) {
        assertThat(mockMvc.put()
                        .uri("/api/dokumente/" + nummer + "/formular/felder/" + nr)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(wert == null ? "{}" : json.writeValueAsString(Map.of("wert", wert)))
                        .with(angemeldet(jonas, Rolle.NUTZER))
                        .with(csrf()))
                .hasStatus(status);
    }

    private void stelleFertig(UUID ich, long nummer, boolean erledigt, boolean fassung, int status) {
        assertThat(mockMvc.put()
                        .uri("/api/dokumente/" + nummer + "/formular")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(
                                Map.of("erledigt", erledigt, "fassung", fassung, "trotzdem", false)))
                        .with(angemeldet(ich, Rolle.NUTZER))
                        .with(csrf()))
                .hasStatus(status);
    }

    private int loesche(UUID ich, long nummer, String rest) {
        return mockMvc.delete()
                .uri("/api/dokumente/" + nummer + "/formular" + rest)
                .with(angemeldet(ich, Rolle.NUTZER))
                .with(csrf())
                .exchange()
                .getResponse()
                .getStatus();
    }

    private void liesErneut(long nummer) throws Exception {
        UUID dokument = daten.neu("select id from dokument where nummer = ?", nummer);
        daten.aendere("update formular set text = 'veraltet' where dokument_id = ?", dokument);
        Zugriff.alsDienst(() -> {
            auftraege.stelleEin(
                    NeuerAuftrag.fuer("formular_lesen").mitAngaben(Map.of("dokument", dokument.toString())));
            return true;
        });
        warteBis(() -> Zugriff.alsDienst(
                () -> jdbc.sql("select zugeordnet and text <> 'veraltet' from formular where dokument_id = ?")
                        .param(dokument)
                        .query(Boolean.class)
                        .single()));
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
        Path datei = Testformulare.zeilenAls(ordner, "zaehler.pdf", "Name", "Ihre Kundennummer", "Zählerstand");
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
