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
import io.github.damaurer.wuehlmaus.testsatz.Testdokument.Wiedergabe;
import io.github.damaurer.wuehlmaus.testsatz.Testsatz;
import io.github.damaurer.wuehlmaus.texte.MitProgrammen;
import io.github.damaurer.wuehlmaus.texte.Testformulare;
import io.github.damaurer.wuehlmaus.texte.Testpapier;
import io.github.damaurer.wuehlmaus.texte.Testunterschrift;
import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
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
    private static Path schluessel;

    @TempDir
    private Path ordner;

    @DynamicPropertySource
    static void ordner(DynamicPropertyRegistry angaben) throws IOException {
        Path datei = Files.writeString(schluessel.resolve("hauptschluessel"), "1:" + "A".repeat(43) + "=");
        angaben.add("wuehlmaus.hauptschluessel", datei::toString);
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
        aendere(nummer, 15, "x", 409); // Es ist keine Unterschrift hinterlegt.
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
        String kennung = datei(nummer).substring(0, 36);
        try (var dateien = Files.walk(ablage)) {
            assertThat(dateien.map(Path::toString)
                            .filter(eine -> eine.contains("ausgefüllt") && eine.contains(kennung)))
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

    /** „Text an die Stelle setzen, Felder verschieben“, vom Foto bis zur fertigen Fassung */
    @Test
    @ExtendWith(MitProgrammen.class)
    void fuelltEinFotografiertesFormular() throws Exception {
        long nummer = lies(Files.write(
                ordner.resolve("anmeldung.jpg"), Testsatz.bilde("anmeldung", Wiedergabe.FOTO, Testpapier.linien())));
        gehoert(nummer, jonas);
        JsonNode ansicht = ansicht(jonas, nummer, "");
        assertThat(ansicht.path("ohneFelder").asBoolean()).isTrue();
        assertThat(ansicht.path("unsicher").asBoolean()).isFalse();
        assertThat(felder(ansicht))
                .filteredOn(feld -> feld.wert() != null)
                .extracting(Feld::beschriftung, Feld::wert)
                .contains(tuple("Name", "Beispiel"), tuple("Vorname", "Jonas"), tuple("IBAN", IBAN));
        byte[] vorher = hole(jonas, nummer, "/seiten/1/bild").getContentAsByteArray();

        // Verschieben gilt nur für die Person selbst.
        List<Integer> neueLage = List.of(1000, 9000, 4000, 9200);
        assertThat(lege(nummer, "PUT", "/felder/1/lage", 1, neueLage).getStatus())
                .isEqualTo(204);
        JsonNode feld = feld(ansicht(jonas, nummer, ""), 1);
        assertThat(feld.path("verschoben").asBoolean()).isTrue();
        assertThat(json.convertValue(feld.path("lage"), Integer[].class)).containsExactlyElementsOf(neueLage);
        assertThat(ansicht(jonas, nummer, "").path("stand")).isNotEqualTo(ansicht.path("stand"));
        assertThat(hole(jonas, nummer, "/seiten/1/bild").getContentAsByteArray())
                .isNotEqualTo(vorher);
        assertThat(feld(ansicht(mira, nummer, "?trotzdem=true"), 1).path("lage"))
                .isEqualTo(feld(ansicht, 1).path("lage"));

        for (List<Integer> falsch : List.of(
                List.of(1, 2, 3), List.of(0, 0, 10_001, 500), List.of(500, 0, 400, 500), List.of(0, 0, 5000, 10))) {
            assertThat(lege(nummer, "PUT", "/felder/1/lage", 1, falsch).getStatus())
                    .isEqualTo(400);
        }
        assertThat(lege(nummer, "PUT", "/felder/1/lage", 2, neueLage).getStatus())
                .isEqualTo(400);
        assertThat(lege(nummer, "PUT", "/felder/99/lage", 1, neueLage).getStatus())
                .isEqualTo(404);

        // Eigener Text, wo die App nichts gefunden hat
        MockHttpServletResponse neues = lege(nummer, "POST", "/felder", 1, List.of(5000, 8000, 8000, 8200));
        assertThat(neues.getStatus()).isEqualTo(200);
        int eigenes = json.readTree(neues.getContentAsByteArray()).path("nr").asInt();
        aendere(nummer, eigenes, "Mitglied seit 2019", 204);
        assertThat(feld(ansicht(jonas, nummer, ""), eigenes).path("eigenes").asBoolean())
                .isTrue();

        // An den Nummern der Felder hängen schon Einträge. Liest die App den Scan noch einmal, bleiben sie.
        UUID dokument = daten.neu("select id from dokument where nummer = ?", nummer);
        daten.aendere("update formular set text = 'bleibt' where dokument_id = ?", dokument);
        stelleEin(dokument);
        warteBis(() -> Zugriff.alsDienst(() ->
                jdbc.sql("""
                        select not exists (select from auftrag where art = 'formular_lesen' and beendet_am is null
                                                                 and angaben ->> 'dokument' = ?)
                        """).param(dokument.toString()).query(Boolean.class).single()));
        assertThat((String) Zugriff.alsDienst(() -> jdbc.sql("select text from formular where dokument_id = ?")
                        .param(dokument)
                        .query(String.class)
                        .single()))
                .isEqualTo("bleibt");

        MockHttpServletResponse kopie = hole(jonas, nummer, "/datei");
        assertThat(URLDecoder.decode(kopie.getHeader("Content-Disposition"), StandardCharsets.UTF_8))
                .contains(" ausgefüllt.pdf");
        assertThat(text(kopie)).contains("Beispiel", "Jonas", "Mitglied seit 2019");
        stelleFertig(jonas, nummer, true, true, 204);
        assertThat(lege(nummer, "PUT", "/felder/1/lage", 1, neueLage).getStatus())
                .isEqualTo(409);
        JsonNode fassung = ansicht(jonas, nummer, "").path("fassungen").get(0);
        assertThat(fassung.path("name").asString()).endsWith(".pdf");
        assertThat(text(hole(jonas, nummer, "/fassungen/" + fassung.path("id").asString())))
                .contains("Mitglied seit 2019");
        assertThat((String) Zugriff.alsDienst(
                        () -> jdbc.sql("select mime from datei where fassung_am is not null and id = ?::uuid")
                                .param(fassung.path("id").asString())
                                .query(String.class)
                                .single()))
                .isEqualTo("application/pdf");
        stelleFertig(jonas, nummer, false, false, 204);

        assertThat(loesche(jonas, nummer, "/felder/1/lage")).isEqualTo(204);
        assertThat(loesche(jonas, nummer, "/felder/" + eigenes + "/lage")).isEqualTo(204);
        JsonNode danach = ansicht(jonas, nummer, "");
        assertThat(danach.path("felder")).isEqualTo(ansicht.path("felder"));
        assertThat((int) Zugriff.alsDienst(() -> jdbc.sql("select count(*) from formulareintrag where nr = ?")
                        .param(eigenes)
                        .query(Integer.class)
                        .single()))
                .isZero();
    }

    /** „Bei unsicherer Erkennung wird die Abschreibliste angeboten“ */
    @Test
    void ohneLinienGibtEsNurDieAngabenZumAbschreiben() throws Exception {
        long nummer = lies(Files.write(ordner.resolve("blass.pdf"), Testpapier.ohneLinien()));
        gehoert(nummer, jonas);
        JsonNode ansicht = ansicht(jonas, nummer, "");
        assertThat(ansicht.path("unsicher").asBoolean()).isTrue();
        assertThat(felder(ansicht))
                .extracting(Feld::beschriftung, Feld::wert)
                .contains(tuple("Name", "Jonas Beispiel"), tuple("Geburtsdatum", "14.03.1986"));
        assertThat(feld(ansicht, 1).path("lage").isArray()).isFalse();
        assertThat(text(hole(jonas, nummer, "/datei"))).doesNotContain("Jonas Beispiel");

        // Gibt die Person dem Feld einen Platz, steht es auch dort.
        assertThat(lege(nummer, "PUT", "/felder/1/lage", 1, List.of(3000, 2000, 8000, 2200))
                        .getStatus())
                .isEqualTo(204);
        assertThat(text(hole(jonas, nummer, "/datei"))).contains("Jonas Beispiel");
    }

    @Test
    void felderEinerDateiLassenSichNichtVerschieben() throws Exception {
        long nummer = lies(Testformulare.pdf(ordner));
        gehoert(nummer, jonas);
        assertThat(ansicht(jonas, nummer, "").path("ohneFelder").asBoolean()).isFalse();
        List<Integer> lage = List.of(1000, 1000, 4000, 1200);
        assertThat(lege(nummer, "PUT", "/felder/1/lage", 1, lage).getStatus()).isEqualTo(400);
        assertThat(lege(nummer, "POST", "/felder", 1, lage).getStatus()).isEqualTo(400);
    }

    private MockHttpServletResponse lege(long nummer, String methode, String rest, int seite, List<Integer> lage) {
        return mockMvc.method(HttpMethod.valueOf(methode))
                .uri("/api/dokumente/" + nummer + "/formular" + rest)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("seite", seite, "lage", lage, "unterschrift", false)))
                .with(angemeldet(jonas, Rolle.NUTZER))
                .with(csrf())
                .exchange()
                .getResponse();
    }

    private static JsonNode feld(JsonNode ansicht, int nr) {
        return ansicht.path("felder")
                .valueStream()
                .filter(feld -> feld.path("nr").asInt() == nr)
                .findFirst()
                .orElseThrow();
    }

    private static String text(MockHttpServletResponse kopie) throws Exception {
        assertThat(kopie.getStatus()).isEqualTo(200);
        try (PDDocument pdf = Loader.loadPDF(kopie.getContentAsByteArray())) {
            return new PDFTextStripper().getText(pdf);
        }
    }

    /**
     * Pflichttest: „Keine andere Person, auch nicht der Verwalter, erhält Bild oder unterschriebene Fassung über die App“
     */
    @Test
    void dieUnterschriftBekommtNurWemSieGehoert() throws Exception {
        long nummer = lies(Testformulare.pdf(ordner));
        gehoert(nummer, jonas);
        hinterlege(jonas, 204);
        byte[] bild = bild(jonas, Rolle.NUTZER).getContentAsByteArray();
        assertThat(bild).isNotEmpty();

        JsonNode ansicht = ansicht(jonas, nummer, "");
        assertThat(ansicht.path("unterschrift").asString()).isEqualTo("BEREIT");
        assertThat(felder(ansicht).get(14)).isEqualTo(new Feld("Unterschrift", "x", "UNTERSCHRIFT", null));
        assertThat(Testunterschrift.in(hole(jonas, nummer, "/datei").getContentAsByteArray()))
                .hasSize(1);
        stelleFertig(jonas, nummer, true, true, 204);

        List<JsonNode> fassungen =
                ansicht(jonas, nummer, "").path("fassungen").valueStream().toList();
        assertThat(fassungen)
                .extracting(eine -> eine.path("unterschrieben").asBoolean())
                .containsExactlyInAnyOrder(true, false);
        String unterschrieben = fassungen.stream()
                .filter(eine -> eine.path("unterschrieben").asBoolean())
                .map(eine -> "/fassungen/" + eine.path("id").asString())
                .findFirst()
                .orElseThrow();
        assertThat(Testunterschrift.in(hole(jonas, nummer, unterschrieben).getContentAsByteArray()))
                .hasSize(1);

        for (Rolle rolle : Rolle.values()) {
            assertThat(bild(mira, rolle).getStatus()).isEqualTo(404);
            assertThat(als(mira, rolle, "/api/unterschrift").getContentAsString())
                    .contains("KEINE")
                    .doesNotContain("verlauf.unterschrift");

            // Ohne Unterschrift sieht sie dieselbe Fassung, die andere gibt es für sie nicht.
            String adresse = "/api/dokumente/" + nummer + "/formular";
            JsonNode ihre = json.readTree(als(mira, rolle, adresse).getContentAsByteArray())
                    .path("fassungen");
            assertThat(ihre).hasSize(1);
            assertThat(ihre.get(0).path("unterschrieben").asBoolean()).isFalse();
            MockHttpServletResponse ohne = als(
                    mira,
                    rolle,
                    adresse + "/fassungen/" + ihre.get(0).path("id").asString());
            assertThat(Testunterschrift.in(ohne.getContentAsByteArray())).isEmpty();
            assertThat(text(hole(jonas, nummer, unterschrieben))).isEqualTo(text(ohne));
            assertThat(als(mira, rolle, adresse + unterschrieben).getStatus()).isEqualTo(404);
            assertThat(json.readTree(
                                    als(mira, rolle, "/api/dokumente/" + nummer).getContentAsByteArray())
                            .path("dateien")
                            .valueStream()
                            .filter(eine -> eine.path("ausgefuellt").asBoolean()))
                    .hasSize(1);
            assertThat(als(mira, rolle, "/api/verlauf?dokument=" + nummer).getContentAsString())
                    .contains("verlauf.formularErledigt")
                    .doesNotContain("verlauf.unterschrift");

            // Auch wer es mit den eigenen Angaben ausfüllt, bekommt keine fremde Unterschrift.
            JsonNode trotzdem =
                    json.readTree(als(mira, rolle, adresse + "?trotzdem=true").getContentAsByteArray());
            assertThat(felder(trotzdem).get(14).wert()).isNull();
            assertThat(Testunterschrift.in(
                            als(mira, rolle, adresse + "/datei?trotzdem=true").getContentAsByteArray()))
                    .isEmpty();
        }
        assertThat(loesche(mira, nummer, unterschrieben)).isEqualTo(404);

        // Im offenen Archiv liegt nur die Fassung ohne.
        warteBis(() ->
                ort(nummer, false).startsWith("Archiv/") && ort(nummer, true).startsWith("Beschränkt/"));
        assertThat(Testunterschrift.in(Files.readAllBytes(ablage.resolve(ort(nummer, false)))))
                .isEmpty();
        assertThat(ort(nummer, true)).contains("unterschrieben");
        assertThat(Testunterschrift.in(hole(jonas, nummer, unterschrieben).getContentAsByteArray()))
                .hasSize(1);

        // In der Datenbank steht das Bild nur verschlüsselt.
        String gespeichert = Zugriff.alsDienst(
                () -> jdbc.sql("""
                        select encode(z.geheimnis, 'escape') from unterschrift u join zugang z on z.id = u.zugang_id
                         where u.person_id = ?
                        """).param(jonas).query(String.class).single());
        assertThat(gespeichert)
                .doesNotContain(Base64.getEncoder().encodeToString(bild).substring(0, 40));
    }

    /** „Mit einem Tipp entfernbar“ und „Jede Verwendung steht im Protokoll“ */
    @Test
    void jedeVerwendungStehtImProtokoll() throws Exception {
        long nummer = lies(Testformulare.pdf(ordner));
        gehoert(nummer, jonas);
        aendere(nummer, 15, "x", 409);
        hinterlege(jonas, 204);
        String mit = ansicht(jonas, nummer, "").path("stand").asString();
        byte[] seite = hole(jonas, nummer, "/seiten/1/bild").getContentAsByteArray();
        assertThat(verwendungen(jonas)).as("Ansehen zählt nicht").isEmpty();
        hole(jonas, nummer, "/datei");
        hole(jonas, nummer, "/seiten/1/bild?druck=true");
        assertThat(verwendungen(jonas))
                .containsExactly("verlauf.unterschrift.gedruckt", "verlauf.unterschrift.gespeichert");
        assertThat(als(jonas, Rolle.NUTZER, "/api/verlauf?dokument=" + nummer).getContentAsString())
                .contains("verlauf.unterschrift.gedruckt");

        aendere(nummer, 15, "", 204);
        JsonNode ohne = ansicht(jonas, nummer, "");
        assertThat(felder(ohne).get(14)).isEqualTo(new Feld("Unterschrift", null, null, "GELEERT"));
        assertThat(ohne.path("stand").asString()).isNotEqualTo(mit);
        assertThat(hole(jonas, nummer, "/seiten/1/bild").getContentAsByteArray())
                .isNotEqualTo(seite);
        hole(jonas, nummer, "/datei");
        assertThat(verwendungen(jonas)).hasSize(2);
        aendere(nummer, 15, null, 204);
        stelleFertig(jonas, nummer, true, true, 204);
        assertThat(verwendungen(jonas)).hasSize(3).first().isEqualTo("verlauf.unterschrift.abgelegt");
        stelleFertig(jonas, nummer, false, false, 204);

        // Eine neue ersetzt die alte, danach ist es ein anderes Bild.
        hinterlege(jonas, 204);
        assertThat(ansicht(jonas, nummer, "").path("stand").asString()).isNotEqualTo(mit);
        assertThat(mockMvc.delete()
                        .uri("/api/unterschrift")
                        .with(angemeldet(jonas, Rolle.NUTZER))
                        .with(csrf()))
                .hasStatus(204);
        assertThat(bild(jonas, Rolle.NUTZER).getStatus()).isEqualTo(404);
        assertThat(felder(ansicht(jonas, nummer, "")).get(14).grund()).isEqualTo("UNTERSCHRIFT");
        assertThat((int) Zugriff.alsDienst(
                        () -> jdbc.sql("select count(*) from zugang z where not exists (select from unterschrift u"
                                        + " where u.zugang_id = z.id) and z.id not in (select zugang_id from postfach"
                                        + " where zugang_id is not null)")
                                .query(Integer.class)
                                .single()))
                .as("Das Bild ist weg")
                .isZero();
    }

    /** „Einsetzen nur in Formulare, die sich an diese Person richten“ */
    @Test
    void unterschreibenKannNurAnWenSichDasFormularRichtet() throws Exception {
        long nummer = lies(Testformulare.pdf(ordner));
        gehoert(nummer, mira);
        hinterlege(jonas, 204);
        assertThat(felder(ansicht(jonas, nummer, "?trotzdem=true")).get(14))
                .isEqualTo(new Feld("Unterschrift", null, null, "UNTERSCHRIFT"));
        aendere(nummer, 15, "x", 403);
        List<Integer> lage = List.of(1000, 1000, 4000, 1500);
        assertThat(unterschreibe(nummer, lage).getStatus()).isEqualTo(403);

        // Gehört es beiden, ist offen, wer unterschreibt. Von selbst geschieht es dann nicht.
        gehoert(nummer, jonas);
        daten.aendere(
                "insert into dokument_besitzer (dokument_id, person_id) select id, ? from dokument where nummer = ?",
                mira,
                nummer);
        assertThat(felder(ansicht(jonas, nummer, "")).get(14).wert()).isNull();
        aendere(nummer, 15, "x", 204);
        assertThat(felder(ansicht(jonas, nummer, "")).get(14).quelle()).isEqualTo("UNTERSCHRIFT");

        // Gehört es danach nur noch jemand anderem, steht sie nirgends mehr.
        gehoert(nummer, mira);
        assertThat(Testunterschrift.in(
                        hole(jonas, nummer, "/datei?trotzdem=true").getContentAsByteArray()))
                .isEmpty();

        assertThat(hinterlege(jonas, "kein Bild".getBytes(StandardCharsets.UTF_8)))
                .isEqualTo(400);
    }

    /** „Hinweis, wenn ein Original auf Papier verlangt wird“, und wo nur eine Linie gedruckt ist */
    @Test
    void setztSieAuchFreiAufEinPdf() throws Exception {
        long nummer = lies(Testformulare.zeilenAls(
                ordner, "vollmacht.pdf", "Name", "Vorname", "Bitte im Original zurück, Anmerkung"));
        gehoert(nummer, jonas);
        hinterlege(jonas, 204);
        JsonNode ansicht = ansicht(jonas, nummer, "");
        assertThat(ansicht.path("originalVerlangt").asBoolean()).isTrue();
        assertThat(ansicht.path("felder")).hasSize(3);

        MockHttpServletResponse neues = unterschreibe(nummer, List.of(1000, 5000, 4000, 5500));
        assertThat(neues.getStatus()).isEqualTo(200);
        int nr = json.readTree(neues.getContentAsByteArray()).path("nr").asInt();
        JsonNode feld = feld(ansicht(jonas, nummer, ""), nr);
        assertThat(feld.path("eigenes").asBoolean()).isTrue();
        assertThat(feld.path("wert").path("quelle").asString()).isEqualTo("UNTERSCHRIFT");
        var vorher = Testunterschrift.in(hole(jonas, nummer, "/datei").getContentAsByteArray());
        assertThat(vorher).hasSize(1);
        assertThat(vorher.getFirst().getLowerLeftX()).isBetween(59f, 60f);
        assertThat(vorher.getFirst().getLowerLeftY()).isBetween(378f, 380f);

        // Verschieben und entfernen geht, andere Felder liegen weiter fest.
        assertThat(lege(nummer, "PUT", "/felder/" + nr + "/lage", 1, List.of(5000, 5000, 8000, 5500))
                        .getStatus())
                .isEqualTo(204);
        assertThat(Testunterschrift.in(hole(jonas, nummer, "/datei").getContentAsByteArray())
                        .getFirst()
                        .getLowerLeftX())
                .isBetween(297f, 298f);
        assertThat(loesche(jonas, nummer, "/felder/" + nr + "/lage")).isEqualTo(204);
        assertThat(ansicht(jonas, nummer, "").path("felder")).hasSize(3);

        long word = lies(Testformulare.word(ordner));
        gehoert(word, jonas);
        assertThat(unterschreibe(word, List.of(1000, 5000, 4000, 5500)).getStatus())
                .isEqualTo(400);
    }

    private MockHttpServletResponse unterschreibe(long nummer, List<Integer> lage) {
        return mockMvc.post()
                .uri("/api/dokumente/" + nummer + "/formular/felder")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("seite", 1, "lage", lage, "unterschrift", true)))
                .with(angemeldet(jonas, Rolle.NUTZER))
                .with(csrf())
                .exchange()
                .getResponse();
    }

    private void hinterlege(UUID ich, int status) throws IOException {
        assertThat(hinterlege(ich, Testunterschrift.png(600, 240))).isEqualTo(status);
    }

    private int hinterlege(UUID ich, byte[] bild) {
        return mockMvc.put()
                .uri("/api/unterschrift")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("bild", bild)))
                .with(angemeldet(ich, Rolle.NUTZER))
                .with(csrf())
                .exchange()
                .getResponse()
                .getStatus();
    }

    private MockHttpServletResponse bild(UUID ich, Rolle rolle) {
        return als(ich, rolle, "/api/unterschrift/bild");
    }

    private MockHttpServletResponse als(UUID ich, Rolle rolle, String adresse) {
        return mockMvc.get()
                .uri(adresse)
                .with(angemeldet(ich, rolle))
                .exchange()
                .getResponse();
    }

    private List<String> verwendungen(UUID ich) throws Exception {
        return json.readTree(als(ich, Rolle.NUTZER, "/api/unterschrift").getContentAsByteArray())
                .path("verwendungen")
                .valueStream()
                .map(eine -> eine.path("text").path("schluessel").asString())
                .toList();
    }

    /** Wo die Fassung liegt. */
    private String ort(long nummer, boolean unterschrieben) {
        return Zugriff.alsDienst(() ->
                jdbc.sql("""
                        select f.pfad from datei f join dokument d on d.id = f.dokument_id
                         where d.nummer = ? and f.fassung_am is not null and f.unterschrieben = ?
                        """).params(nummer, unterschrieben).query(String.class).single());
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

    private void stelleEin(UUID dokument) {
        Zugriff.alsDienst(() -> {
            auftraege.stelleEin(
                    NeuerAuftrag.fuer("formular_lesen").mitAngaben(Map.of("dokument", dokument.toString())));
            return true;
        });
    }

    private void liesErneut(long nummer) throws Exception {
        UUID dokument = daten.neu("select id from dokument where nummer = ?", nummer);
        daten.aendere("update formular set text = 'veraltet' where dokument_id = ?", dokument);
        stelleEin(dokument);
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
