package io.github.damaurer.wuehlmaus.versand;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import com.icegreen.greenmail.store.MailFolder;
import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.personen.Person.Rolle;
import io.github.damaurer.wuehlmaus.postfaecher.Testmailserver;
import io.github.damaurer.wuehlmaus.texte.Testformulare;
import io.github.damaurer.wuehlmaus.texte.Testunterschrift;
import io.github.damaurer.wuehlmaus.versand.Testsendeserver.Stelle;
import jakarta.mail.Multipart;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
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

/** Vom ausgefüllten Formular bis zum Mailserver. */
@SpringBootTest(
        properties = {
            "wuehlmaus.versand.takt=100ms",
            "wuehlmaus.abholer.takt=100ms",
            "wuehlmaus.auftraege.nachfrage=50ms"
        })
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class FormularversandTest {

    @TempDir
    private static Path ablage;

    @TempDir
    private static Path schluessel;

    @TempDir
    private Path ordner;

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

    private Testdokumente daten;
    private UUID jonas;
    private UUID mira;
    private String marke;
    private String amt;
    private UUID postfach;
    private MailFolder gesendet;

    @BeforeEach
    void beginne() throws Exception {
        daten = new Testdokumente(jdbc);
        jonas = daten.person("Jonas Beispiel");
        mira = daten.person("Mira Beispiel");
        marke = UUID.randomUUID().toString().substring(0, 8);
        amt = "Stadt Musterhausen " + marke;
        sendeserver.angenommen.clear();
        sendeserver.abbruch = null;
        sendeserver.absage = null;
        postfach = verbinde(jonas, "jonas");
        gesendet = mailserver.ordner(mailserver.konto("jonas-" + marke + "@example.org"), "Gesendet");
        assertThat(sende(jonas, HttpMethod.PUT, "/api/unterschrift", bild(), 204))
                .isNotNull();
    }

    /** „Ein Formular mit Unterschrift kann nur die unterschreibende Person verschicken“ */
    @Test
    void unterschriebenesVerschicktNurWerUnterschriebenHat() throws Exception {
        UUID dokument = formular();
        String adresse = adresse(dokument);
        UUID karte = bereiteVor(dokument, "amt@stadt.example");
        JsonNode anhang = karte(karte).path("anhaenge").get(0);
        assertThat(anhang.path("name").asString()).isEqualTo("Betreuungsantrag unterschrieben.pdf");
        assertThat(anhang.path("unterschrieben").asBoolean()).isTrue();
        String fassung = anhang.path("fassung").asString();

        // Bis zum Versand sieht davon niemand sonst etwas, und am Formular ändert sich nichts mehr.
        JsonNode formular = lies(jonas, adresse + "/formular");
        assertThat(formular.path("email").asString()).isEqualTo(karte.toString());
        assertThat(formular.has("erledigt")).isFalse();
        assertThat(formular.path("fassungen")).isEmpty();
        assertThat(lies(mira, adresse + "/formular").path("fassungen")).isEmpty();
        assertThat(lies(mira, adresse + "/formular").has("email")).isFalse();
        for (UUID person : List.of(jonas, mira)) {
            assertThat(lies(person, adresse).path("dateien")).hasSize(1);
        }
        sende(jonas, HttpMethod.PUT, adresse + "/formular/felder/1", Map.of("wert", "Anders"), 409);
        sende(jonas, HttpMethod.POST, adresse + "/formular/versand", anschreiben(postfach, "amt@stadt.example"), 409);

        // Mira kommt nicht daran, auch nicht, wenn der Anhang schon auf ihrer Karte stünde.
        UUID ihres = verbinde(mira, "mira");
        sende(mira, HttpMethod.GET, adresse + "/formular/fassungen/" + fassung, null, 404);
        sende(mira, HttpMethod.POST, "/api/versand", mitFassung(ihres, fassung), 404);
        assertThat(mirasVersuch(ihres, dokument, fassung)).isFalse();

        bestaetige(karte);
        warteBis(() -> karte(karte).path("zustand").asString().equals("GESENDET"));
        var teile = (Multipart)
                Testmailserver.nachricht(sendeserver.angenommen.getFirst()).getContent();
        assertThat(teile.getCount()).isEqualTo(2);
        assertThat(teile.getBodyPart(1).getFileName()).isEqualTo("Betreuungsantrag unterschrieben.pdf");
        assertThat(Testunterschrift.in(teile.getBodyPart(1).getInputStream().readAllBytes()))
                .hasSize(1);

        formular = lies(jonas, adresse + "/formular");
        assertThat(formular.path("erledigt").path("person").asString()).isEqualTo("Jonas Beispiel");
        assertThat(formular.has("email")).isFalse();
        assertThat(formular.path("fassungen")).hasSize(2);
        JsonNode verschickt = lies(jonas, adresse + "/versand").get(0);
        assertThat(verschickt.path("empfaenger").asString()).isEqualTo("amt@stadt.example");
        assertThat(verschickt.path("fassungen").get(0).asString()).isEqualTo(fassung);
        assertThat(lies(mira, adresse + "/formular").path("fassungen"))
                .singleElement()
                .satisfies(eine ->
                        assertThat(eine.path("unterschrieben").asBoolean()).isFalse());
        assertThat(lies(mira, adresse + "/versand")).isEmpty();
        String verlauf = "/api/verlauf?dokument=" + daten.nummer(dokument);
        assertThat(lies(jonas, verlauf).toString()).contains("verlauf.unterschrift.verschickt");
        assertThat(lies(mira, verlauf).toString())
                .contains("verlauf.formularErledigt")
                .doesNotContain("verlauf.unterschrift");

        // Auch danach verschickt sie nur, wer unterschrieben hat. Die ohne Unterschrift kann jeder nehmen, der sie
        // sieht.
        sende(mira, HttpMethod.POST, "/api/versand", mitFassung(ihres, fassung), 404);
        assertThat(mirasVersuch(ihres, dokument, fassung)).isFalse();
        sende(jonas, HttpMethod.POST, "/api/versand", mitFassung(postfach, fassung), 200);
        String ohne = lies(mira, adresse + "/formular")
                .path("fassungen")
                .get(0)
                .path("id")
                .asString();
        sende(mira, HttpMethod.POST, "/api/versand", mitFassung(ihres, ohne), 200);

        // Ist die Fassung gelöscht, wird der Anhang nie zum leeren Original.
        UUID zweite = id(sende(jonas, HttpMethod.POST, "/api/versand", mitFassung(postfach, fassung), 200));
        String pruefwert = karte(zweite).path("pruefwert").asString();
        sende(jonas, HttpMethod.DELETE, adresse + "/formular/fassungen/" + fassung, null, 204);
        assertThat(karte(zweite).path("anhaenge").get(0).has("dokument")).isFalse();
        sende(jonas, HttpMethod.POST, "/api/versand/" + zweite + "/bestaetigung", Map.of("pruefwert", pruefwert), 409);
        assertThat(sendeserver.angenommen).hasSize(1);
    }

    /** „Ein gefälschtes Testformular mit fremder Adresse löst die Warnung aus“ */
    @Test
    void warntVorFremderAdresseImFormular() throws Exception {
        UUID brief =
                brief(amt + " GmbH", "Fragen? kontakt@stadt-musterhausen.example\nAn: jonas-" + marke + "@example.org");
        // Eine Fälschung macht die nächste nicht glaubwürdig.
        seite(formular(), "Zurück an antrag@stadt-musterhausen-service.example.");
        UUID dokument = formular();
        seite(dokument, "Zurück an antrag@stadt-musterhausen-service.example.");
        // Ein zweites Schreiben des Fälschers danach beweist nichts.
        brief(amt, "antrag@stadt-musterhausen-service.example");
        brief("Sportverein " + marke, "verein@example.com");

        JsonNode vorschlaege =
                lies(jonas, adresse(dokument) + "/formular/versand").path("empfaenger");
        assertThat(vorschlaege)
                .extracting(einer -> einer.path("adresse").asString())
                .containsExactly("kontakt@stadt-musterhausen.example", "antrag@stadt-musterhausen-service.example");
        assertThat(vorschlaege.get(0).has("warnung")).isFalse();
        assertThat(texte(vorschlaege.get(0).path("herkunft")))
                .singleElement()
                .asString()
                .startsWith("Bekannt aus");
        assertThat(texte(vorschlaege.get(1).path("herkunft"))).containsExactly("Steht im Formular auf Seite 1.");
        assertThat(vorschlaege.get(1).path("warnung").toString()).contains("versand.warnung.fremd");

        UUID falsch = bereiteVor(dokument, "antrag@stadt-musterhausen-service.example");
        assertThat(texte(karte(falsch).path("warnungen")))
                .anySatisfy(warnung -> assertThat(warnung)
                        .startsWith("antrag@stadt-musterhausen-service.example passt nicht zu " + amt)
                        .contains("kontakt@stadt-musterhausen.example"))
                .anySatisfy(warnung -> assertThat(warnung).contains("noch nie Kontakt"));
        sende(jonas, HttpMethod.DELETE, "/api/versand/" + falsch, null, 204);

        UUID richtig = bereiteVor(dokument, "antraege@post.stadt-musterhausen.example");
        assertThat(texte(karte(richtig).path("warnungen")))
                .singleElement()
                .asString()
                .contains("noch nie Kontakt");
        // Mira sieht den Brief nicht, also erfährt sie auch nichts daraus.
        daten.beschraenkeDokument(brief, jonas);
        assertThat(lies(mira, adresse(dokument) + "/formular/versand").toString())
                .contains("versand.warnung.ungeprueft")
                .doesNotContain("kontakt@");
        // Mehr Aufrufe, als es Verbindungen zur Datenbank gibt: Keiner darf seine behalten.
        for (int i = 0; i < 12; i++) {
            lies(jonas, adresse(dokument) + "/formular/versand");
        }
        daten.aendere("update dokument set absender_id = null where id = ?", dokument);
        assertThat(lies(mira, adresse(dokument) + "/formular/versand").toString())
                .contains("versand.warnung.ohneAbsender");
    }

    @Test
    void werVerwirftKannWiederAendern() throws Exception {
        UUID dokument = formular();
        String formular = adresse(dokument) + "/formular";
        sende(jonas, HttpMethod.POST, formular + "/versand", anschreiben(postfach, "keine Adresse"), 400);
        assertThat(entwuerfe(dokument)).isZero();
        long vorher = dateien();

        UUID karte = bereiteVor(dokument, "amt@stadt.example");
        assertThat(entwuerfe(dokument)).isEqualTo(2);
        assertThat(dateien()).isEqualTo(vorher + 2);
        sende(jonas, HttpMethod.DELETE, "/api/versand/" + karte, null, 204);
        assertThat(entwuerfe(dokument)).isZero();
        assertThat(dateien()).isEqualTo(vorher);
        sende(jonas, HttpMethod.PUT, formular + "/felder/1", Map.of("wert", "Anders"), 204);

        // Erledigt es inzwischen jemand anderes, steht das auf der Karte und verlangt einen zweiten Blick.
        UUID zweite = bereiteVor(dokument, "amt@stadt.example");
        String pruefwert = karte(zweite).path("pruefwert").asString();
        sende(mira, HttpMethod.PUT, formular, Map.of("erledigt", true, "fassung", false, "trotzdem", false), 204);
        sende(jonas, HttpMethod.POST, "/api/versand/" + zweite + "/bestaetigung", Map.of("pruefwert", pruefwert), 409);
        assertThat(texte(karte(zweite).path("warnungen")))
                .anySatisfy(warnung -> assertThat(warnung).contains("inzwischen als erledigt"));
    }

    /** Erledigt ist es erst, wenn feststeht, dass es hinausging. */
    @Test
    void einAbbruchLaesstDasFormularOffen() throws Exception {
        UUID dokument = formular();
        String formular = adresse(dokument) + "/formular";
        UUID karte = bereiteVor(dokument, "amt@stadt.example");
        sendeserver.absage = Stelle.EMPFAENGER;
        bestaetige(karte);
        warteBis(() -> karte(karte).has("fehler"));
        sendeserver.absage = null;
        assertThat(lies(jonas, formular).has("erledigt")).isFalse();
        assertThat(lies(jonas, formular).path("email").asString()).isEqualTo(karte.toString());

        sendeserver.abbruch = Stelle.ANTWORT;
        bestaetige(karte);
        warteBis(() -> karte(karte).path("zustand").asString().equals("UNKLAR")
                        && !karte(karte).path("wirdGesucht").asBoolean()
                || versuche(karte) > 0);
        sendeserver.abbruch = null;
        assertThat(lies(jonas, formular).has("erledigt")).isFalse();
        assertThat(lies(jonas, formular).has("email"))
                .as("Sonst ginge es nie weiter")
                .isFalse();

        Testmailserver.lege(gesendet, sendeserver.angenommen.getFirst());
        sende(jonas, HttpMethod.POST, "/api/versand/" + karte + "/suche", null, 204);
        warteBis(() -> karte(karte).path("zustand").asString().equals("GESENDET"));
        assertThat(lies(jonas, formular).has("erledigt")).isTrue();
        assertThat(lies(jonas, formular).path("fassungen")).hasSize(2);
        assertThat(sendeserver.angenommen).hasSize(1);
    }

    /** Umgeht alles davor: Die Datenbank selbst lässt es nicht zu. */
    private boolean mirasVersuch(UUID ihres, UUID dokument, String fassung) {
        UUID karte = daten.neu("""
                insert into versandkarte (person_id, postfach_id, empfaenger, betreff, text)
                values (?, ?, 'x@example.com', 'x', 'x') returning id
                """, mira, ihres);
        daten.aendere("""
                insert into versandanhang (karte_id, dokument_id, nr, name, sha256, groesse, fassung_id)
                select ?, dokument_id, 1, 'x', sha256, groesse, id from datei where dokument_id = ? and id = ?
                """, karte, dokument, UUID.fromString(fassung));
        return Zugriff.alsPerson(
                mira,
                () -> jdbc.sql(
                                "select bestaetige_versand(?, versand_pruefwert(?), gen_random_uuid(), gen_random_uuid()::text, 'x', sha256('x'), 1)")
                        .params(karte, karte)
                        .query(Boolean.class)
                        .single());
    }

    private UUID formular() throws Exception {
        UUID dokument = daten.dokument(daten.ordner(null), null);
        daten.aendere("update dokument set titel = 'Betreuungsantrag', gemeinsam = false where id = ?", dokument);
        daten.aendere("insert into dokument_besitzer (dokument_id, person_id) values (?, ?)", dokument, jonas);
        absender(dokument, amt);
        byte[] inhalt = Files.readAllBytes(Testformulare.pdf(ordner));
        String pfad = marke + "/" + dokument + ".pdf";
        Files.createDirectories(ablage.resolve(marke));
        Files.write(ablage.resolve(pfad), inhalt);
        byte[] summe = MessageDigest.getInstance("SHA-256").digest(inhalt);
        daten.aendere("""
                insert into datei (dokument_id, ablage_id, pfad, sha256, groesse, mime)
                select ?, id, ?, ?, ?, 'application/pdf' from ablage
                """, dokument, pfad, summe, inhalt.length);
        daten.aendere("""
                insert into formular (dokument_id, sha256, gesperrt, unvollstaendig, text, zugeordnet, zugeordnet_am)
                values (?, ?, false, false, '', true, now())
                """, dokument, summe);
        daten.aendere("""
                insert into formularfeld (dokument_id, nr, seite, art, beschriftung, lage)
                values (?, 1, 1, 'text', 'Name', null), (?, 15, 1, 'unterschrift', 'Unterschrift', '{1000,8000,4000,8500}')
                """, dokument, dokument);
        return dokument;
    }

    private UUID brief(String absender, String text) {
        UUID dokument = daten.dokument(daten.ordner(null), null);
        absender(dokument, absender);
        seite(dokument, text);
        return dokument;
    }

    private void seite(UUID dokument, String text) {
        daten.aendere(
                "insert into seite (dokument_id, nr, text, gewinnung) values (?, 1, ?, 'textebene')", dokument, text);
    }

    private void absender(UUID dokument, String name) {
        daten.aendere("insert into absender (name) values (?) on conflict do nothing", name);
        daten.aendere(
                "update dokument set absender_id = (select id from absender where name = ?) where id = ?",
                name,
                dokument);
    }

    private long entwuerfe(UUID dokument) {
        return Zugriff.alsDienst(
                () -> jdbc.sql("select count(*) from datei where dokument_id = ? and versandkarte_id is not null")
                        .param(dokument)
                        .query(Long.class)
                        .single());
    }

    /** Ausgefüllte Fassungen, die noch nicht im Archiv liegen. */
    private long dateien() throws Exception {
        Path intern = ablage.resolve("Intern");
        if (!Files.exists(intern)) {
            return 0;
        }
        try (var dateien = Files.list(intern)) {
            return dateien.filter(datei -> datei.getFileName().toString().endsWith(".pdf"))
                    .count();
        }
    }

    private int versuche(UUID karte) {
        return Zugriff.alsDienst(() -> jdbc.sql("select max(versuche) from sendung where karte_id = ?")
                .param(karte)
                .query(Integer.class)
                .single());
    }

    private String adresse(UUID dokument) {
        return "/api/dokumente/" + daten.nummer(dokument);
    }

    private static Map<String, Object> anschreiben(UUID postfach, String empfaenger) {
        return Map.of("postfach", postfach, "empfaenger", empfaenger, "betreff", "Antrag", "text", "Anbei der Antrag.");
    }

    private static Map<String, Object> mitFassung(UUID postfach, String fassung) {
        return Map.of(
                "postfach",
                postfach,
                "empfaenger",
                "amt@stadt.example",
                "betreff",
                "Antrag",
                "text",
                "Anbei",
                "fassungen",
                List.of(fassung));
    }

    private static Map<String, String> bild() throws Exception {
        return Map.of("bild", Base64.getEncoder().encodeToString(Testunterschrift.png(600, 240)));
    }

    private UUID bereiteVor(UUID dokument, String empfaenger) {
        return id(sende(
                jonas,
                HttpMethod.POST,
                adresse(dokument) + "/formular/versand",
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
