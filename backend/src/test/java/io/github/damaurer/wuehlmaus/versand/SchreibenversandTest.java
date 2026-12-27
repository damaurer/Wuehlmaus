package io.github.damaurer.wuehlmaus.versand;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.personen.Person.Rolle;
import io.github.damaurer.wuehlmaus.postfaecher.Testmailserver;
import io.github.damaurer.wuehlmaus.texte.Testunterschrift;
import jakarta.mail.Multipart;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Vom Vertrag über den Entwurf einer Kündigung bis zum Mailserver. */
@SpringBootTest(
        properties = {
            "wuehlmaus.versand.takt=100ms",
            "wuehlmaus.abholer.takt=100ms",
            "wuehlmaus.auftraege.nachfrage=50ms"
        })
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class SchreibenversandTest {

    @TempDir
    private static Path ablage;

    @TempDir
    private static Path schluessel;

    private static Testmailserver mailserver;
    private static Testsendeserver sendeserver;

    @BeforeAll
    static void starte() throws Exception {
        mailserver = new Testmailserver();
        sendeserver = new Testsendeserver(mailserver.zertifikat(), false);
    }

    @AfterAll
    static void beende() throws Exception {
        sendeserver.close();
        mailserver.close();
    }

    @DynamicPropertySource
    static void einstellungen(DynamicPropertyRegistry angaben) throws Exception {
        angaben.add("wuehlmaus.ablage", ablage::toString);
        Path datei = Files.writeString(
                schluessel.resolve("hauptschluessel"),
                "1:" + Base64.getEncoder().encodeToString(new byte[32]));
        angaben.add("wuehlmaus.hauptschluessel", datei::toString);
    }

    @Autowired
    private MockMvcTester mockMvc;

    @Autowired
    private JsonMapper json;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private Clock uhr;

    private static final DateTimeFormatter TAG = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    private Testdokumente daten;
    private UUID jonas;
    private UUID mira;
    private String marke;
    private String firma;
    private LocalDate heute;
    private UUID postfach;

    @BeforeEach
    void beginne() throws Exception {
        daten = new Testdokumente(jdbc);
        jonas = daten.person("Jonas Beispiel");
        mira = daten.person("Mira Beispiel");
        marke = UUID.randomUUID().toString().substring(0, 8);
        firma = "Stadtwerke Musterstadt " + marke;
        heute = LocalDate.now(uhr);
        sendeserver.angenommen.clear();
        sendeserver.abbruch = null;
        sendeserver.absage = null;
        postfach = verbinde(jonas, "jonas");
        daten.aendere("""
                insert into stammdatum (person_id, art, wert, vergleichswert, herkunft)
                values (?, 'anschrift', 'Ahornweg 7, 54321 Ahausen', 'ahornweg754321ahausen', 'eingabe')
                """, jonas);
        assertThat(sende(jonas, HttpMethod.PUT, "/api/unterschrift", bild(), 204))
                .isNotNull();
    }

    /** „Aus einem Testvertrag entsteht ein vollständiger Kündigungsentwurf“ und „Jede eingesetzte Angabe zeigt ihre Herkunft“ */
    @Test
    void ausEinemVertragEntstehtEineVollstaendigeKuendigung() throws Exception {
        UUID vertrag = vertrag();
        LocalDate ende = heute.plusMonths(10).minusDays(1);
        JsonNode schreiben = lies(jonas, adresse(vertrag) + "/schreiben/KUENDIGUNG");

        assertThat(schreiben.path("fehlt")).isEmpty();
        assertThat(wert(schreiben, "NAME")).isEqualTo("Jonas Beispiel");
        assertThat(wert(schreiben, "ANSCHRIFT")).isEqualTo("Ahornweg 7\n54321 Ahausen");
        assertThat(wert(schreiben, "EMPFAENGER")).isEqualTo(firma + "\nEnergieweg 1\n12345 Musterstadt");
        assertThat(wert(schreiben, "DATUM")).isEqualTo(TAG.format(heute));
        assertThat(wert(schreiben, "VERTRAGSNUMMER")).isEqualTo("S-4711");
        assertThat(wert(schreiben, "KUNDENNUMMER")).isEqualTo("K-0815");
        assertThat(wert(schreiben, "TERMIN")).isEqualTo(TAG.format(ende));
        assertThat(wert(schreiben, "TEXT"))
                .contains("fristgerecht zum " + TAG.format(ende) + ", hilfsweise zum nächstmöglichen Termin");
        assertThat(wert(schreiben, "UNTERSCHRIFT")).isNotEmpty();
        assertThat(schreiben.path("angaben")).isNotEmpty().allSatisfy(angabe -> {
            assertThat(angabe.path("wert").asString()).isNotBlank();
            assertThat(Deutsch.von(json.treeToValue(angabe.path("herkunft").path("text"), Text.class)))
                    .isNotBlank();
        });
        JsonNode stelle = angabe(schreiben, "VERTRAGSNUMMER").path("herkunft").path("stelle");
        assertThat(stelle.path("dokument").asLong()).isEqualTo(daten.nummer(vertrag));
        assertThat(stelle.path("seite").asInt()).isEqualTo(1);
        assertThat(angabe(schreiben, "EMPFAENGER").path("herkunft").path("art").asString())
                .isEqualTo("DOKUMENT");
        assertThat(texte(schreiben.path("hinweise")))
                .singleElement()
                .asString()
                .contains("muss bis " + TAG.format(heute.plusMonths(7).minusDays(1)));
        assertThat(schreiben.path("form").path("vorgabe").asString()).isEqualTo("TEXTFORM");

        assertThat(text(sende(jonas, HttpMethod.GET, adresse(vertrag) + "/schreiben/KUENDIGUNG/datei", null, 200)))
                .contains("Jonas Beispiel", "Energieweg 1", "Vertragsnummer: S-4711", "kündige ich den oben genannten");
        // Mira sieht den Vertrag, aber nichts von Jonas. Die Unterschrift setzt sie nicht ein.
        JsonNode miras = lies(mira, adresse(vertrag) + "/schreiben/KUENDIGUNG");
        assertThat(miras.toString()).doesNotContain("Ahornweg");
        assertThat(wert(miras, "UNTERSCHRIFT")).isEmpty();
        assertThat(texte(miras.path("hinweise")))
                .anySatisfy(hinweis -> assertThat(hinweis).contains("gehört Jonas Beispiel"));
        sende(
                mira,
                HttpMethod.PUT,
                adresse(vertrag) + "/schreiben/KUENDIGUNG/felder/UNTERSCHRIFT",
                Map.of("wert", "x"),
                403);
    }

    @Test
    void eigeneAngabenGehenVorBisManNeuBeginnt() throws Exception {
        UUID vertrag = vertrag();
        String adresse = adresse(vertrag) + "/schreiben/KUENDIGUNG";
        sende(jonas, HttpMethod.PUT, adresse + "/felder/TERMIN", Map.of("wert", "1.2.2030"), 204);
        sende(jonas, HttpMethod.PUT, adresse + "/felder/TERMIN", Map.of("wert", "31.2.2030"), 400);
        sende(jonas, HttpMethod.PUT, adresse + "/felder/KUNDENNUMMER", Map.of("wert", ""), 204);
        sende(jonas, HttpMethod.PUT, adresse + "/felder/ANLIEGEN", Map.of("wert", "x"), 404);
        JsonNode schreiben = lies(jonas, adresse);
        assertThat(wert(schreiben, "TEXT")).contains("fristgerecht zum 01.02.2030");
        assertThat(angabe(schreiben, "TERMIN").path("herkunft").path("art").asString())
                .isEqualTo("SELBST");
        assertThat(angabe(schreiben, "TERMIN").path("vorschlag").asString())
                .isEqualTo(TAG.format(heute.plusMonths(10).minusDays(1)));
        assertThat(angabe(schreiben, "KUNDENNUMMER").has("wert")).isFalse();
        assertThat(wert(lies(mira, adresse), "TERMIN"))
                .isEqualTo(TAG.format(heute.plusMonths(10).minusDays(1)));

        sende(jonas, HttpMethod.PUT, adresse + "/felder/EMPFAENGER", Map.of("wert", ""), 204);
        assertThat(lies(jonas, adresse).path("fehlt").toString()).contains("EMPFAENGER");
        sende(jonas, HttpMethod.GET, adresse + "/datei", null, 409);
        sende(jonas, HttpMethod.POST, adresse + "/ablage", null, 409);
        sende(jonas, HttpMethod.GET, adresse + "/seiten/1/bild", null, 200);
        sende(jonas, HttpMethod.GET, adresse + "/seiten/2/bild", null, 404);

        sende(jonas, HttpMethod.DELETE, adresse + "/felder", null, 204);
        assertThat(lies(jonas, adresse).path("angaben"))
                .allSatisfy(angabe ->
                        assertThat(angabe.path("geaendert").asBoolean()).isFalse());
    }

    /** Auch ohne Datei, denn manche Verträge hat jemand nur von Hand eingetragen. */
    @Test
    void abgelegtLiegtEsBeimDokument() throws Exception {
        UUID vertrag = vertrag();
        String adresse = adresse(vertrag);
        sende(jonas, HttpMethod.POST, adresse + "/schreiben/KUENDIGUNG/ablage", null, 204);
        JsonNode abgelegte = lies(jonas, adresse + "/schreiben").path("abgelegte");
        assertThat(abgelegte)
                .hasSize(2)
                .allSatisfy(fassung ->
                        assertThat(fassung.path("schreiben").asString()).isEqualTo("KUENDIGUNG"));
        // Unterschriebenes sieht nur, wer unterschrieben hat.
        assertThat(lies(mira, adresse + "/schreiben").path("abgelegte")).hasSize(1);
        warteBis(() -> lies(jonas, adresse).path("dateien").toString().contains("Strom Kündigung unterschrieben.pdf"));
        assertThat(lies(jonas, adresse).path("dateien").toString()).contains("Strom Kündigung.pdf");
        assertThat(lies(jonas, adresse + "/formular").path("fassungen")).isEmpty();
        String verlauf = "/api/verlauf?dokument=" + daten.nummer(vertrag);
        assertThat(lies(mira, verlauf).toString())
                .contains("verlauf.schreiben.kuendigung")
                .doesNotContain("verlauf.unterschrift");
        assertThat(lies(jonas, verlauf).toString()).contains("verlauf.unterschrift.abgelegt");
        sende(
                jonas,
                HttpMethod.DELETE,
                adresse + "/formular/fassungen/" + abgelegte.get(0).path("id").asString(),
                null,
                204);
        assertThat(lies(jonas, adresse + "/schreiben").path("abgelegte")).hasSize(1);
    }

    @Test
    void verschicktWirdErstNachDerBestaetigung() throws Exception {
        UUID vertrag = vertrag();
        String adresse = adresse(vertrag) + "/schreiben/KUENDIGUNG";
        sende(jonas, HttpMethod.PUT, adresse + "/felder/TERMIN", Map.of("wert", "1.2.2030"), 204);
        JsonNode vorschlag = lies(jonas, adresse + "/versand");
        assertThat(vorschlag.path("betreff").asString()).isEqualTo("Kündigung: Strom");
        JsonNode empfaenger = vorschlag.path("empfaenger").get(0);
        assertThat(empfaenger.path("adresse").asString()).isEqualTo("service@stadtwerke.example");
        assertThat(empfaenger.has("warnung"))
                .as("Bei einer Kündigung zählt auch der Vertrag")
                .isFalse();

        UUID karte = bereiteVor(vertrag, "wer@anderswo.example");
        assertThat(texte(karte(karte).path("warnungen")))
                .anySatisfy(warnung -> assertThat(warnung).contains("passt nicht zu " + firma))
                .noneSatisfy(warnung -> assertThat(warnung).contains("Formular"));
        assertThat(lies(jonas, adresse).path("email").asString()).isEqualTo(karte.toString());
        assertThat(lies(jonas, adresse(vertrag) + "/schreiben/REKLAMATION").has("email"))
                .isFalse();
        sende(jonas, HttpMethod.PUT, adresse + "/felder/TERMIN", Map.of("wert", ""), 409);
        assertThat(lies(jonas, adresse(vertrag) + "/schreiben").path("abgelegte"))
                .isEmpty();
        sende(jonas, HttpMethod.DELETE, "/api/versand/" + karte, null, 204);
        assertThat(sendeserver.angenommen).isEmpty();
        assertThat(wert(lies(jonas, adresse), "TERMIN")).isEqualTo("01.02.2030");

        UUID zweite = bereiteVor(vertrag, "service@stadtwerke.example");
        bestaetige(zweite);
        warteBis(() -> karte(zweite).path("zustand").asString().equals("GESENDET"));
        var teile = (Multipart)
                Testmailserver.nachricht(sendeserver.angenommen.getFirst()).getContent();
        assertThat(teile.getBodyPart(1).getFileName()).isEqualTo("Strom Kündigung unterschrieben.pdf");
        byte[] pdf = teile.getBodyPart(1).getInputStream().readAllBytes();
        assertThat(text(pdf)).contains("fristgerecht zum 01.02.2030");
        assertThat(Testunterschrift.in(pdf)).hasSize(1);
        JsonNode danach = lies(jonas, adresse);
        assertThat(danach.has("email")).isFalse();
        assertThat(danach.path("abgelegte")).hasSize(2);
        assertThat(angabe(danach, "TERMIN").path("geaendert").asBoolean()).isFalse();
    }

    @Test
    void warntWennEineEmailNichtGenuegt() throws Exception {
        UUID vertrag = vertrag();
        daten.aendere(
                "update seite set text = replace(text, 'bedarf der Textform', 'bedarf der Schriftform') where dokument_id = ?",
                vertrag);
        JsonNode schreiben = lies(jonas, adresse(vertrag) + "/schreiben/KUENDIGUNG");
        assertThat(schreiben.path("form").path("satz").asString()).isEqualTo("Die Kündigung bedarf der Schriftform.");
        // Eine eingesetzte Unterschrift genügt dann nicht.
        assertThat(wert(schreiben, "UNTERSCHRIFT")).isEmpty();
        assertThat(texte(
                        karte(bereiteVor(vertrag, "service@stadtwerke.example")).path("warnungen")))
                .anySatisfy(warnung -> assertThat(warnung).contains("Die Kündigung bedarf der Schriftform."));
    }

    @Test
    void reklamationUndAenderung() throws Exception {
        UUID rechnung = dokument("Rechnung Juli", "Rechnungsnummer R-77");
        daten.aendere("""
                insert into fakt (dokument_id, seite, anfang, ende, art, bezeichnung, wert, vergleichswert, pruefung)
                values (?, 1, 16, 20, 'nummer', 'rechnungsnummer', 'R-77', 'r77', 'text')
                """, rechnung);
        String adresse = adresse(rechnung) + "/schreiben/";
        assertThat(lies(jonas, adresse(rechnung) + "/schreiben")
                        .path("moeglich")
                        .toString())
                .isEqualTo("[\"REKLAMATION\",\"AENDERUNG\"]");
        sende(jonas, HttpMethod.GET, adresse + "KUENDIGUNG", null, 404);
        JsonNode reklamation = lies(jonas, adresse + "REKLAMATION");
        assertThat(wert(reklamation, "RECHNUNGSNUMMER")).isEqualTo("R-77");
        assertThat(reklamation.path("fehlt").toString()).isEqualTo("[\"ANLIEGEN\"]");
        sende(
                jonas,
                HttpMethod.PUT,
                adresse + "REKLAMATION/felder/ANLIEGEN",
                Map.of("wert", "Zu viel berechnet."),
                204);
        reklamation = lies(jonas, adresse + "REKLAMATION");
        assertThat(reklamation.path("fehlt")).isEmpty();
        assertThat(wert(reklamation, "TEXT")).contains("Zu viel berechnet.");

        JsonNode aenderung = lies(jonas, adresse + "AENDERUNG");
        assertThat(wert(aenderung, "TEXT")).contains("Meine neue Anschrift:\nAhornweg 7\n54321 Ahausen");
        assertThat(wert(aenderung, "BETREFF")).isEqualTo("Meine neue Anschrift");
        sende(
                jonas,
                HttpMethod.PUT,
                adresse + "AENDERUNG/felder/NEUE_IBAN",
                Map.of("wert", "DE02120300000000202051"),
                204);
        assertThat(wert(lies(jonas, adresse + "AENDERUNG"), "TEXT")).contains("IBAN DE02 1203 0000 0000 2020 51");
    }

    /** Die Werte kommen aus dem Vorhaben, und wer Bescheid weiß, steht danach dort. */
    @Test
    void beimUmzugStehtDasNeueSchonImSchreiben() throws Exception {
        UUID vertrag = vertrag();
        UUID zweiter = dokument("Gas", "Dein Gasvertrag");
        daten.aendere("""
                insert into fakt (dokument_id, seite, anfang, ende, art, wert, vergleichswert, pruefung)
                values (?, 1, 0, 4, 'vertrag', 'G-0042', 'NUMMER G0042', 'text')
                """, zweiter);
        daten.aendere("insert into vertragsdokument (dokument_id, zuordnung) values (?, 'eigener')", zweiter);
        String neu = "Neue Allee 3, 98765 Neustadt";
        Map<String, Object> umzug =
                Map.of("anschrift", neu, "gueltigAb", heute.plusDays(20).toString());
        sende(jonas, HttpMethod.PUT, "/api/mitteilungen", umzug, 204);

        String adresse = adresse(vertrag) + "/schreiben/AENDERUNG";
        JsonNode schreiben = lies(jonas, adresse);
        assertThat(wert(schreiben, "ANSCHRIFT")).startsWith("Ahornweg 7");
        assertThat(wert(schreiben, "NEUE_ANSCHRIFT")).isEqualTo("Neue Allee 3\n98765 Neustadt");
        assertThat(wert(schreiben, "NEUE_IBAN")).isEmpty();
        assertThat(wert(schreiben, "GUELTIG_AB")).isEqualTo(TAG.format(heute.plusDays(20)));
        assertThat(angabe(schreiben, "NEUE_ANSCHRIFT")
                        .path("herkunft")
                        .path("art")
                        .asString())
                .isEqualTo("UMZUG");
        assertThat(wert(schreiben, "VERTRAGSNUMMER")).contains("S-4711").contains("G-0042");
        // Gekündigt wird nur der eine.
        assertThat(wert(lies(jonas, adresse(vertrag) + "/schreiben/KUENDIGUNG"), "VERTRAGSNUMMER"))
                .isEqualTo("S-4711");
        assertThat(lies(mira, "/api/mitteilungen").path("empfaenger")).isEmpty();

        UUID karte = id(sende(
                jonas,
                HttpMethod.POST,
                adresse + "/versand",
                anschreiben(postfach, "service@stadtwerke.example"),
                200));
        assertThat(stand()).isEqualTo("OFFEN");
        bestaetige(karte);
        warteBis(() -> stand().equals("VERSCHICKT"));

        sende(jonas, HttpMethod.PUT, "/api/mitteilungen", Map.of("anschrift", neu, "gueltigAb", heute.toString()), 204);
        assertThat(wert(lies(jonas, adresse), "ANSCHRIFT")).startsWith("Neue Allee 3");
    }

    private String stand() {
        return lies(jonas, "/api/mitteilungen")
                .path("empfaenger")
                .valueStream()
                .filter(einer -> einer.path("name").asString().equals(firma))
                .findFirst()
                .orElseThrow()
                .path("stand")
                .asString();
    }

    /** Endet in zehn Monaten, drei Monate vorher ist zu kündigen. */
    private UUID vertrag() {
        UUID vertrag = dokument(
                "Strom",
                firma + " GmbH · Energieweg 1 · 12345 Musterstadt\n\nJonas Beispiel\nAhornweg 7\n54321 Ahausen\n\n"
                        + "Die Kündigung bedarf der Textform. Fragen an service@stadtwerke.example");
        List<String> angaben = new ArrayList<>(List.of(
                "NUMMER S4711",
                "KUNDE K0815",
                "KOSTEN 50.00 MONAT",
                "BEGINN " + heute.minusMonths(14),
                "LAUFZEIT 24",
                "VERLAENGERUNG 12",
                "FRIST 3 MONATE LAUFZEITENDE"));
        for (int i = 0; i < angaben.size(); i++) {
            daten.aendere("""
                    insert into fakt (dokument_id, seite, anfang, ende, art, wert, vergleichswert, pruefung)
                    values (?, 1, ?, ?, 'vertrag', ?, ?, 'text')
                    """, vertrag, i * 5, i * 5 + 4, i == 0 ? "S-4711" : i == 1 ? "K-0815" : "x", angaben.get(i));
        }
        daten.aendere("insert into vertragsdokument (dokument_id, zuordnung) values (?, 'eigener')", vertrag);
        return vertrag;
    }

    private UUID dokument(String titel, String text) {
        UUID dokument = daten.dokument(daten.ordner(null), null);
        daten.aendere("update dokument set titel = ?, gemeinsam = false where id = ?", titel, dokument);
        daten.aendere("insert into dokument_besitzer (dokument_id, person_id) values (?, ?)", dokument, jonas);
        daten.aendere("insert into absender (name) values (?) on conflict do nothing", firma);
        daten.aendere(
                "update dokument set absender_id = (select id from absender where name = ?) where id = ?",
                firma,
                dokument);
        daten.aendere(
                "insert into seite (dokument_id, nr, text, gewinnung) values (?, 1, ?, 'textebene')", dokument, text);
        return dokument;
    }

    private static JsonNode angabe(JsonNode schreiben, String feld) {
        return schreiben
                .path("angaben")
                .valueStream()
                .filter(angabe -> angabe.path("feld").asString().equals(feld))
                .findFirst()
                .orElseThrow();
    }

    /** Leer, wenn dort nichts steht. */
    private static String wert(JsonNode schreiben, String feld) {
        return angabe(schreiben, feld).path("wert").asString("");
    }

    private static String text(byte[] pdf) throws Exception {
        try (var dokument = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(dokument);
        }
    }

    private String adresse(UUID dokument) {
        return "/api/dokumente/" + daten.nummer(dokument);
    }

    private static Map<String, Object> anschreiben(UUID postfach, String empfaenger) {
        return Map.of("postfach", postfach, "empfaenger", empfaenger, "betreff", "Kündigung", "text", "Anbei.");
    }

    private static Map<String, String> bild() throws Exception {
        return Map.of("bild", Base64.getEncoder().encodeToString(Testunterschrift.png(600, 240)));
    }

    private UUID bereiteVor(UUID dokument, String empfaenger) {
        return id(sende(
                jonas,
                HttpMethod.POST,
                adresse(dokument) + "/schreiben/KUENDIGUNG/versand",
                anschreiben(postfach, empfaenger),
                200));
    }

    private void bestaetige(UUID karte) {
        sende(
                jonas,
                HttpMethod.POST,
                "/api/versand/" + karte + "/bestaetigung",
                Map.of("pruefwert", karte(karte).path("pruefwert").asString()),
                204);
    }

    private UUID verbinde(UUID person, String wer) {
        String adresse = wer + "-" + marke + "@example.org";
        mailserver.konto(adresse);
        sende(
                person,
                HttpMethod.POST,
                "/api/postfaecher",
                Map.of(
                        "adresse",
                        adresse,
                        "passwort",
                        Testmailserver.PASSWORT,
                        "nurFuerMich",
                        true,
                        "rechner",
                        "localhost",
                        "port",
                        mailserver.port(),
                        "verschluesselung",
                        "TLS"),
                204);
        UUID id = Zugriff.alsDienst(() -> jdbc.sql("select id from quelle where name = ?")
                .param(adresse)
                .query(UUID.class)
                .single());
        sende(
                person,
                HttpMethod.PUT,
                "/api/postfaecher/" + id + "/senden",
                Map.of("erlaubt", true, "rechner", "localhost", "port", sendeserver.port(), "verschluesselung", "TLS"),
                204);
        return id;
    }

    private UUID id(byte[] antwort) {
        return UUID.fromString(json.readTree(antwort).path("id").asString());
    }

    private JsonNode karte(UUID id) {
        return lies(jonas, "/api/versand/" + id);
    }

    private List<String> texte(JsonNode texte) {
        return texte.valueStream()
                .map(text -> Deutsch.von(json.treeToValue(text, Text.class)))
                .toList();
    }

    private JsonNode lies(UUID person, String adresse) {
        return json.readTree(sende(person, HttpMethod.GET, adresse, null, 200));
    }

    private byte[] sende(UUID person, HttpMethod art, String adresse, @Nullable Object inhalt, int erwartet) {
        var anfrage = mockMvc.method(art)
                .uri(adresse)
                .with(angemeldet(person, Rolle.NUTZER))
                .with(csrf());
        if (inhalt != null) {
            anfrage.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(inhalt));
        }
        var antwort = anfrage.exchange().getResponse();
        assertThat(antwort.getStatus()).as(art + " " + adresse).isEqualTo(erwartet);
        return antwort.getContentAsByteArray();
    }

    private static void warteBis(BooleanSupplier fertig) throws InterruptedException {
        long ende = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (!fertig.getAsBoolean()) {
            assertThat(System.nanoTime()).as("Das dauert zu lange").isLessThan(ende);
            Thread.sleep(50);
        }
    }
}
