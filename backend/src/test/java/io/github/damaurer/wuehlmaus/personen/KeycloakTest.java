package io.github.damaurer.wuehlmaus.personen;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import jakarta.servlet.http.Cookie;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Collectors;
import org.jsoup.Jsoup;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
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
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;
import tools.jackson.databind.json.JsonMapper;

/** Meldet sich gegen ein echtes Keycloak an und wieder ab, so wie es ein Browser täte. */
@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext
@Import(Datenbankcontainer.class)
class KeycloakTest {

    private static final String PASSWORT = "ganz langes Passwort";

    /** Dasselbe Image wie in {@code deploy/pruefung/betrieb.sh}. */
    @SuppressWarnings("resource")
    private static final GenericContainer<?> KEYCLOAK = new GenericContainer<>("keycloak/keycloak:26.8.4")
            .withCommand("start-dev", "--import-realm")
            .withCopyFileToContainer(
                    MountableFile.forHostPath("../deploy/pruefung/keycloak-realm.json"),
                    "/opt/keycloak/data/import/realm.json")
            .withExposedPorts(8080)
            .waitingFor(Wait.forHttp("/realms/haushalt/.well-known/openid-configuration")
                    .withStartupTimeout(Duration.ofMinutes(4)));

    @DynamicPropertySource
    static void angaben(DynamicPropertyRegistry angaben) {
        KEYCLOAK.start();
        angaben.add(
                "wuehlmaus.anbieter.adresse",
                () -> "http://localhost:" + KEYCLOAK.getMappedPort(8080) + "/realms/haushalt");
        angaben.add("wuehlmaus.anbieter.kennung", () -> "wuehlmaus");
        angaben.add("wuehlmaus.anbieter.geheimnis", () -> "nur-fuer-die-pruefung");
        angaben.add("wuehlmaus.anbieter.eigene-adresse", () -> "http://localhost:18080");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper json;

    private final HttpClient browser = HttpClient.newHttpClient();
    /** Selbst verwaltet: Für localhost gilt „Secure“ im Browser auch ohne HTTPS, in Java nicht. */
    private final Map<String, String> keycloakCookies = new HashMap<>();

    @AfterAll
    static void beende() {
        KEYCLOAK.stop();
    }

    @Test
    void anmeldenUndWiederAbmelden() throws Exception {
        Cookie sitzung = rufe(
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
                                PASSWORT))
                .getCookie(Sitzungscookie.NAME);
        await().atMost(Duration.ofSeconds(30)).until(() -> beginne().getCookie("wuehlmaus_anbieter") != null);

        // Bei Keycloak bekannt, hier noch nicht verknüpft
        assertThat(meldeAnBeiKeycloak(beginne(), true).getRedirectedUrl()).isEqualTo("/?anbieter=unbekannt");

        MockHttpServletResponse beginn = rufe("POST", "/api/ich/anbieter", Map.of("passwort", PASSWORT), sitzung);
        String adresse =
                json.readTree(beginn.getContentAsString()).path("adresse").asString();
        // Keycloak kennt den Browser noch und fragt nicht noch einmal.
        assertThat(kehreZurueck(adresse, beginn.getCookie("wuehlmaus_anbieter"), false)
                        .getRedirectedUrl())
                .isEqualTo("/einstellungen?anbieter=verknuepft");

        keycloakCookies.clear();
        MockHttpServletResponse angemeldet = meldeAnBeiKeycloak(beginne(), true);
        assertThat(angemeldet.getRedirectedUrl()).isEqualTo("/");
        Cookie neu = angemeldet.getCookie(Sitzungscookie.NAME);
        mockMvc.perform(request(HttpMethod.GET, "/api/anmeldung").cookie(neu))
                .andExpect(jsonPath("$.person.name").value("Erika"));

        Cookie abgemeldet = rufe("DELETE", "/api/anmeldung", null, neu).getCookie("wuehlmaus_abgemeldet");
        mockMvc.perform(request(HttpMethod.GET, "/api/personen").cookie(neu)).andExpect(status().isUnauthorized());
        // Ohne das käme die nächste Person an diesem Gerät ohne Passwort in Erikas Konto.
        assertThat(meldeAnBeiKeycloak(beginne(abgemeldet), true).getRedirectedUrl())
                .isEqualTo("/");
    }

    private MockHttpServletResponse beginne(Cookie... cookies) throws Exception {
        return rufe("GET", "/api/anmeldung/anbieter", null, cookies);
    }

    private MockHttpServletResponse meldeAnBeiKeycloak(MockHttpServletResponse beginn, boolean fragtNachPasswort)
            throws Exception {
        return kehreZurueck(beginn.getRedirectedUrl(), beginn.getCookie("wuehlmaus_anbieter"), fragtNachPasswort);
    }

    private MockHttpServletResponse kehreZurueck(String adresse, Cookie vorgang, boolean fragtNachPasswort)
            throws Exception {
        HttpResponse<String> antwort = sende(HttpRequest.newBuilder(URI.create(adresse)));
        if (fragtNachPasswort) {
            assertThat(antwort.statusCode()).isEqualTo(200);
            String formular = Jsoup.parse(antwort.body())
                    .selectFirst("form#kc-form-login")
                    .attr("action");
            antwort = sende(HttpRequest.newBuilder(URI.create(formular))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString("username=erika&password="
                            + URLEncoder.encode("nur-fuer-die-pruefung", StandardCharsets.UTF_8))));
        }
        assertThat(antwort.statusCode()).isEqualTo(302);
        URI zurueck = URI.create(antwort.headers().firstValue("Location").orElseThrow());
        assertThat(zurueck.getPath()).isEqualTo("/api/anmeldung/anbieter/antwort");
        return rufe("GET", zurueck.getRawPath() + "?" + zurueck.getRawQuery(), null, vorgang);
    }

    private HttpResponse<String> sende(HttpRequest.Builder anfrage) throws Exception {
        if (!keycloakCookies.isEmpty()) {
            anfrage.header(
                    "Cookie",
                    keycloakCookies.entrySet().stream()
                            .map(cookie -> cookie.getKey() + "=" + cookie.getValue())
                            .collect(Collectors.joining("; ")));
        }
        HttpResponse<String> antwort = browser.send(anfrage.build(), HttpResponse.BodyHandlers.ofString());
        for (String cookie : antwort.headers().allValues("Set-Cookie")) {
            String[] teile = cookie.split(";")[0].split("=", 2);
            keycloakCookies.put(teile[0], teile[1]);
        }
        return antwort;
    }

    private MockHttpServletResponse rufe(String methode, String adresse, Object inhalt, Cookie... cookies)
            throws Exception {
        var anfrage = request(HttpMethod.valueOf(methode), URI.create(adresse)).with(csrf());
        if (cookies.length > 0) {
            anfrage.cookie(cookies);
        }
        if (inhalt != null) {
            anfrage.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(inhalt));
        }
        return mockMvc.perform(anfrage).andReturn().getResponse();
    }
}
