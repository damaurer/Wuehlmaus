package io.github.damaurer.wuehlmaus.personen;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.personen.Probedienst.Unterschrift;
import jakarta.servlet.http.Cookie;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.util.UriComponents;
import org.springframework.web.util.UriComponentsBuilder;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

/** Mit einem erfundenen Dienst, der auch falsche Antworten gibt. */
@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext
@ExtendWith(OutputCaptureExtension.class)
@Import(Datenbankcontainer.class)
class AnbieterTest {

    private static final String PASSWORT = "ganz langes Passwort";
    private static final String BEGINN = "/api/anmeldung/anbieter";
    private static final String ANTWORT = BEGINN + "/antwort";
    private static final Probedienst DIENST = new Probedienst();

    /** Eine begonnene Anmeldung: die Adresse beim Dienst und das Cookie dazu. */
    private record Begonnen(UriComponents adresse, Cookie browser) {

        String angabe(String name) {
            return adresse.getQueryParams().getFirst(name);
        }
    }

    @DynamicPropertySource
    static void angaben(DynamicPropertyRegistry angaben) {
        angaben.add("wuehlmaus.anbieter.adresse", () -> DIENST.adresse() + "/");
        angaben.add("wuehlmaus.anbieter.kennung", () -> Probedienst.KENNUNG);
        angaben.add("wuehlmaus.anbieter.geheimnis", () -> Probedienst.GEHEIMNIS);
        angaben.add("wuehlmaus.anbieter.name", () -> "Probe");
        angaben.add("wuehlmaus.anbieter.eigene-adresse", () -> "http://wuehlmaus.example:8080");
        angaben.add("wuehlmaus.anbieter.nachsehen", () -> "200ms");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper json;

    @Autowired
    private PostgreSQLContainer datenbank;

    private Cookie erika;

    @BeforeEach
    void richteEin() throws Exception {
        DIENST.setzeZurueck();
        DIENST.person = UUID.randomUUID().toString();
        await().atMost(Duration.ofSeconds(20)).until(() -> begonnen(rufe("GET", BEGINN, null)) != null);
        Testeinrichtung.leereKonten(datenbank);
        erika = sitzung(rufe(
                "POST",
                "/api/anmeldung/ersteinrichtung",
                Map.of(
                        "code",
                        Testeinrichtung.code(jdbc),
                        "name",
                        "Erika",
                        "anmeldename",
                        "erika",
                        "passwort",
                        PASSWORT)));
    }

    @AfterAll
    static void beende() {
        DIENST.close();
    }

    @Test
    void verknuepftMeldetManSichOhnePasswortAn(CapturedOutput ausgabe) throws Exception {
        rufe("GET", "/api/anmeldung", null)
                .andExpect(jsonPath("$.anbieter.name").value("Probe"))
                .andExpect(jsonPath("$.anbieter.verknuepftAm").doesNotExist());
        assertThat(meldeAn()).isEqualTo("/?anbieter=unbekannt");

        assertThat(verknuepfe(erika)).isEqualTo("/einstellungen?anbieter=verknuepft");
        rufe("GET", "/api/anmeldung", null, erika)
                .andExpect(jsonPath("$.anbieter.verknuepftAm").isNotEmpty());

        Begonnen begonnen = beginne("?ziel=/dokumente/12?seite%3D2");
        assertThat(begonnen.angabe("code_challenge_method")).isEqualTo("S256");
        assertThat(begonnen.angabe("scope")).isEqualTo("openid");
        assertThat(begonnen.angabe("redirect_uri")).isEqualTo("http://wuehlmaus.example:8080" + ANTWORT);
        MockHttpServletResponse antwort = beende(begonnen).andReturn().getResponse();
        assertThat(antwort.getRedirectedUrl()).isEqualTo("/dokumente/12?seite=2");
        Cookie neu = antwort.getCookie(Sitzungscookie.NAME);
        rufe("GET", "/api/personen", null, neu).andExpect(status().isOk());
        assertThat(antwort.getHeaders("Set-Cookie"))
                .filteredOn(cookie -> cookie.startsWith(Sitzungscookie.NAME))
                .singleElement()
                .asString()
                .contains("HttpOnly", "SameSite=Strict");

        assertThat(DIENST.letzterTausch).contains("code_verifier=");
        assertThat(ausgabe)
                .doesNotContain(Probedienst.GEHEIMNIS, DIENST.letztesToken, begonnen.angabe("state"), DIENST.person);
        assertThat(protokoll()).containsExactly("konto_angelegt", "anbieter_verknuepft");
    }

    @Test
    void eineAntwortGiltNurEinmalUndNurInDemselbenBrowser() throws Exception {
        verknuepfe(erika);

        Begonnen begonnen = beginne("");
        assertThat(sitzung(beende(begonnen))).isNotNull();
        abgelaufen(beende(begonnen));

        abgelaufen(rufe("GET", antwortZu(beginne("")), null));
        abgelaufen(rufe("GET", antwortZu(beginne("")), null, new Cookie("wuehlmaus_anbieter", "x".repeat(43))));
        abgelaufen(rufe(
                "GET", ANTWORT + "?code=c&state=erfunden", null, beginne("").browser()));
        abgelaufen(rufe("GET", ANTWORT, null, beginne("").browser()));
    }

    @Test
    void falscheTokensWerdenAbgelehnt() throws Exception {
        verknuepfe(erika);

        for (Unterschrift falsche :
                List.of(Unterschrift.FREMDER_SCHLUESSEL, Unterschrift.KEINE, Unterschrift.GEHEIMNIS)) {
            DIENST.unterschrift = falsche;
            assertThat(meldeAn()).as(falsche.name()).isEqualTo("/?anbieter=ungueltig");
        }
        DIENST.unterschrift = Unterschrift.RICHTIG;

        DIENST.aendere = angaben -> angaben.issuer("http://fremd.example/dienst");
        assertThat(meldeAn()).as("Aussteller").isEqualTo("/?anbieter=ungueltig");
        DIENST.aendere = angaben -> angaben.audience("andere-app");
        assertThat(meldeAn()).as("Empfänger").isEqualTo("/?anbieter=ungueltig");
        DIENST.aendere = angaben -> angaben.claim("nonce", "von-früher");
        assertThat(meldeAn()).as("andere Anmeldung").isEqualTo("/?anbieter=ungueltig");
        DIENST.aendere = angaben -> angaben.issueTime(Date.from(Instant.now().minusSeconds(900)))
                .expirationTime(Date.from(Instant.now().minusSeconds(600)));
        assertThat(meldeAn()).as("Ablauf").isEqualTo("/?anbieter=ungueltig");
        DIENST.aendere = angaben -> angaben;

        DIENST.fehler = "invalid_grant";
        assertThat(meldeAn()).as("Code").isEqualTo("/?anbieter=ungueltig");
        DIENST.fehler = "";
        Begonnen begonnen = beginne("");
        rufe("GET", antwortZu(begonnen) + "&iss=http://fremd.example", null, begonnen.browser())
                .andExpect(header().string("Location", "/?anbieter=ungueltig"));

        assertThat(meldeAn()).as("Gegenprobe").isEqualTo("/");
    }

    @Test
    void werAbbrichtBleibtAbgemeldet() throws Exception {
        Begonnen begonnen = beginne("");
        rufe("GET", ANTWORT + "?error=access_denied&state=" + begonnen.angabe("state"), null, begonnen.browser())
                .andExpect(header().string("Location", "/?anbieter=abgebrochen"));
    }

    @Test
    void gesperrteKommenNichtHinein() throws Exception {
        UUID max = legeAn("max");
        Cookie sitzung = eigenesPasswort("max");
        verknuepfe(sitzung);
        rufe("PUT", "/api/personen/" + max + "/sperre", null, erika).andExpect(status().isNoContent());

        assertThat(meldeAn()).isEqualTo("/?anbieter=gesperrt");

        rufe("DELETE", "/api/personen/" + max + "/sperre", null, erika).andExpect(status().isNoContent());
        assertThat(meldeAn()).isEqualTo("/");
    }

    @Test
    void zuruecksetzenLoestDieVerknuepfung() throws Exception {
        UUID max = legeAn("max");
        verknuepfe(eigenesPasswort("max"));

        rufe("PUT", "/api/personen/" + max + "/passwort", Map.of("passwort", PASSWORT), erika)
                .andExpect(status().isNoContent());

        assertThat(meldeAn()).isEqualTo("/?anbieter=unbekannt");
    }

    @Test
    void verknuepfenBrauchtDasPasswortUndEineGueltigeSitzung() throws Exception {
        rufe("POST", "/api/ich/anbieter", Map.of("passwort", "falsch"), erika)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.text").value(Deutsch.lautet(containsString("Passwort"))));
        rufe("POST", "/api/ich/anbieter", Map.of("passwort", PASSWORT)).andExpect(status().isUnauthorized());

        Begonnen begonnen = beginneVerknuepfung(erika);
        rufe("DELETE", "/api/anmeldung", null, erika).andExpect(status().isNoContent());
        beende(begonnen).andExpect(header().string("Location", "/einstellungen?anbieter=abgemeldet"));
        assertThat(meldeAn()).isEqualTo("/?anbieter=unbekannt");
    }

    @Test
    void dieselbePersonGehoertNurZuEinemKonto() throws Exception {
        legeAn("max");
        Cookie max = eigenesPasswort("max");
        verknuepfe(erika);

        assertThat(verknuepfe(max)).isEqualTo("/einstellungen?anbieter=vergeben");

        rufe("DELETE", "/api/ich/anbieter", null, erika).andExpect(status().isNoContent());
        assertThat(meldeAn()).isEqualTo("/?anbieter=unbekannt");
        assertThat(verknuepfe(max)).isEqualTo("/einstellungen?anbieter=verknuepft");
        assertThat(protokoll())
                .containsExactly(
                        "konto_angelegt",
                        "konto_angelegt",
                        "passwort_geaendert",
                        "anbieter_verknuepft",
                        "anbieter_getrennt",
                        "anbieter_verknuepft");
    }

    @Test
    void faelltDerDienstAusGehtEsMitDemPasswortWeiter() throws Exception {
        verknuepfe(erika);
        DIENST.ausgefallen = true;

        assertThat(meldeAn()).isEqualTo("/?anbieter=gestoert");
        Cookie sitzung = sitzung(rufe("POST", "/api/anmeldung", Map.of("anmeldename", "erika", "passwort", PASSWORT)));
        erwarteHinweis(sitzung, "anbieter.stoerung.nichtErreichbar");
        legeAn("max");
        rufe("GET", "/api/zustand", null, eigenesPasswort("max"))
                .andExpect(jsonPath("$.hinweise[*].schluessel")
                        .value(org.hamcrest.Matchers.not(hasItem("anbieter.stoerung.nichtErreichbar"))));

        DIENST.ausgefallen = false;
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(hinweise(sitzung)).doesNotContain("anbieter.stoerung."));
        assertThat(meldeAn()).isEqualTo("/");
    }

    @Test
    void falscheAngabenErfaehrtDerVerwalter() throws Exception {
        verknuepfe(erika);
        DIENST.fehler = "invalid_client";
        assertThat(meldeAn()).isEqualTo("/?anbieter=gestoert");
        erwarteHinweis(erika, "anbieter.stoerung.zugangsdaten");
        DIENST.fehler = "";
        assertThat(meldeAn()).isEqualTo("/");
        assertThat(hinweise(erika)).doesNotContain("anbieter.stoerung.");

        DIENST.aussteller = "http://fremd.example/dienst";
        erwarteHinweis(erika, "anbieter.stoerung.andererAussteller");
        rufe("GET", BEGINN, null).andExpect(header().string("Location", "/?anbieter=gestoert"));
        DIENST.aussteller = DIENST.adresse();

        DIENST.tokenAdresse = "http://fremd.example/token";
        erwarteHinweis(erika, "anbieter.stoerung.andererRechner");
        rufe("GET", BEGINN, null).andExpect(header().string("Location", "/?anbieter=gestoert"));
    }

    @Test
    void nachDemAbmeldenFragtDerDienstWiederNachDemPasswort() throws Exception {
        assertThat(beginne("").angabe("prompt")).isNull();

        Cookie abgemeldet = rufe("DELETE", "/api/anmeldung", null, erika)
                .andReturn()
                .getResponse()
                .getCookie("wuehlmaus_abgemeldet");

        assertThat(begonnen(rufe("GET", BEGINN, null, abgemeldet)).angabe("prompt"))
                .isEqualTo("login");
    }

    @Test
    void begonnenWirdNurUnterDerEigenenAdresse() throws Exception {
        String umleitung = mockMvc.perform(request(HttpMethod.GET, URI.create(BEGINN + "?ziel=/eingang"))
                        .header("Host", "192.168.178.20:8080"))
                .andReturn()
                .getResponse()
                .getRedirectedUrl();
        assertThat(umleitung)
                .isEqualTo("http://wuehlmaus.example:8080" + BEGINN + "?umgeleitet=true&erneut=false&ziel=%2Feingang");
        for (String adresse : List.of(BEGINN, BEGINN + "?umgeleitet=true")) {
            String host = adresse.equals(BEGINN) ? "WUEHLMAUS.example:8080" : "192.168.178.20:8080";
            mockMvc.perform(request(HttpMethod.GET, URI.create(adresse)).header("Host", host))
                    .andExpect(header().string("Location", containsString(DIENST.adresse())));
        }
    }

    @Test
    void danachGehtEsNurAufEigeneSeiten() throws Exception {
        verknuepfe(erika);
        for (String fremd : List.of("https://fremd.example", "//fremd.example", "/\\fremd.example", "/%09/fremd", "")) {
            Begonnen begonnen = begonnen(mockMvc.perform(
                    request(HttpMethod.GET, URI.create(BEGINN)).param("ziel", fremd.replace("%09", "\t"))));
            beende(begonnen).andExpect(header().string("Location", "/"));
        }
    }

    private String meldeAn() throws Exception {
        return beende(beginne("")).andReturn().getResponse().getRedirectedUrl();
    }

    private Begonnen beginne(String angaben) throws Exception {
        return begonnen(rufe("GET", BEGINN + angaben, null));
    }

    private static Begonnen begonnen(ResultActions antwort) {
        MockHttpServletResponse ergebnis = antwort.andReturn().getResponse();
        Cookie browser = ergebnis.getCookie("wuehlmaus_anbieter");
        return browser == null ? null : begonnen(ergebnis.getRedirectedUrl(), browser);
    }

    private static Begonnen begonnen(String adresse, Cookie browser) {
        assertThat(browser.isHttpOnly()).isTrue();
        assertThat(browser.getAttribute("SameSite")).isEqualTo("Lax");
        UriComponents teile = UriComponentsBuilder.fromUriString(adresse).build();
        var begonnen = new Begonnen(
                UriComponentsBuilder.fromUriString(java.net.URLDecoder.decode(
                                teile.toUriString(), java.nio.charset.StandardCharsets.UTF_8))
                        .build(),
                browser);
        DIENST.nonce = begonnen.angabe("nonce");
        return begonnen;
    }

    private ResultActions beende(Begonnen begonnen) throws Exception {
        return rufe("GET", antwortZu(begonnen), null, begonnen.browser());
    }

    private static String antwortZu(Begonnen begonnen) {
        return ANTWORT + "?code=einmalig&state=" + begonnen.angabe("state");
    }

    private Begonnen beginneVerknuepfung(Cookie sitzung) throws Exception {
        MockHttpServletResponse antwort = rufe("POST", "/api/ich/anbieter", Map.of("passwort", PASSWORT), sitzung)
                .andExpect(status().isOk())
                .andReturn()
                .getResponse();
        return begonnen(
                json.readTree(antwort.getContentAsString()).path("adresse").asString(),
                antwort.getCookie("wuehlmaus_anbieter"));
    }

    private String verknuepfe(Cookie sitzung) throws Exception {
        return beende(beginneVerknuepfung(sitzung)).andReturn().getResponse().getRedirectedUrl();
    }

    private static void abgelaufen(ResultActions antwort) throws Exception {
        antwort.andExpect(header().string("Location", "/?anbieter=abgelaufen"));
        assertThat(sitzung(antwort)).isNull();
    }

    private void erwarteHinweis(Cookie sitzung, String schluessel) {
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(hinweise(sitzung)).contains(schluessel));
    }

    private String hinweise(Cookie sitzung) throws Exception {
        return rufe("GET", "/api/zustand", null, sitzung)
                .andReturn()
                .getResponse()
                .getContentAsString();
    }

    private List<String> protokoll() {
        return Zugriff.alsDienst(
                () -> jdbc.sql("select art from protokoll where betroffene_person_id is not null order by zeit, id")
                        .query(String.class)
                        .list());
    }

    private UUID legeAn(String name) throws Exception {
        rufe(
                        "POST",
                        "/api/personen",
                        Map.of("name", name, "anmeldename", name, "passwort", "vorläufig 123", "rolle", "NUTZER"),
                        erika)
                .andExpect(status().isNoContent());
        return Zugriff.alsDienst(() -> jdbc.sql("select id from person where anmeldename = ?")
                .param(name)
                .query(UUID.class)
                .single());
    }

    private Cookie eigenesPasswort(String name) throws Exception {
        Cookie vorlaeufig =
                sitzung(rufe("POST", "/api/anmeldung", Map.of("anmeldename", name, "passwort", "vorläufig 123")));
        return sitzung(
                rufe("PUT", "/api/ich/passwort", Map.of("bisher", "vorläufig 123", "neu", PASSWORT), vorlaeufig));
    }

    private ResultActions rufe(String methode, String adresse, Object inhalt, Cookie... cookies) throws Exception {
        var anfrage = request(HttpMethod.valueOf(methode), URI.create(adresse)).with(csrf());
        if (Arrays.stream(cookies).allMatch(java.util.Objects::nonNull) && cookies.length > 0) {
            anfrage.cookie(cookies);
        }
        if (inhalt != null) {
            anfrage.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(inhalt));
        }
        return mockMvc.perform(anfrage);
    }

    private static Cookie sitzung(ResultActions antwort) {
        return antwort.andReturn().getResponse().getCookie(Sitzungscookie.NAME);
    }
}
