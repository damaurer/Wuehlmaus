package io.github.damaurer.wuehlmaus.personen;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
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
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
@Import({Datenbankcontainer.class, AnmeldungTest.Beispiel.class})
class AnmeldungTest {

    @RestController
    static class Beispiel {

        @Autowired
        private JdbcClient jdbc;

        @GetMapping("/beispiel/ich")
        String ich() {
            return jdbc.sql("select current_user || ' ' || ich()")
                    .query(String.class)
                    .single();
        }
    }

    private static final String PASSWORT = "ganz langes Passwort";
    private static final String VORLAEUFIG = "vorläufig 123";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper json;

    @Autowired
    private PostgreSQLContainer datenbank;

    private Cookie verwalter;

    @BeforeEach
    void richteEin() throws Exception {
        leereKonten();
        verwalter = sitzung(rufe(null, "POST", "/api/anmeldung/ersteinrichtung", erstesKonto("Erika"))
                .andExpect(status().isNoContent()));
    }

    @Test
    void dieErsteinrichtungGehtNurEinmalUndMeldetGleichAn() throws Exception {
        rufe(verwalter, "GET", "/api/anmeldung", null)
                .andExpect(jsonPath("$.person.name").value("Erika"))
                .andExpect(jsonPath("$.person.rolle").value("VERWALTER"))
                .andExpect(jsonPath("$.person.passwortVorlaeufig").value(false));
        rufe(null, "GET", "/api/anmeldung", null)
                .andExpect(jsonPath("$.eingerichtet").value(true))
                .andExpect(jsonPath("$.person").doesNotExist());

        rufe(null, "POST", "/api/anmeldung/ersteinrichtung", erstesKonto("Gast"))
                .andExpect(status().isConflict());
    }

    @Test
    void beiGleichzeitigerErsteinrichtungGewinntEiner() throws Exception {
        leereKonten();
        try (var arbeiter = Executors.newFixedThreadPool(4)) {
            List<Callable<Integer>> versuche = List.of("a", "b", "c", "d").stream()
                    .map(name -> (Callable<Integer>)
                            () -> rufe(null, "POST", "/api/anmeldung/ersteinrichtung", erstesKonto(name))
                                    .andReturn()
                                    .getResponse()
                                    .getStatus())
                    .toList();
            List<Integer> antworten =
                    arbeiter.invokeAll(versuche).stream().map(Future::resultNow).toList();
            assertThat(antworten).containsExactlyInAnyOrder(204, 409, 409, 409);
        }
    }

    @Test
    void dasCookieIstFuerSkripteUndFremdeSeitenGesperrt() throws Exception {
        MockHttpServletResponse antwort = meldeAn("erika", PASSWORT).andReturn().getResponse();

        assertThat(antwort.getHeaders("Set-Cookie"))
                .filteredOn(cookie -> cookie.startsWith(Sitzungscookie.NAME))
                .singleElement()
                .asString()
                .contains("HttpOnly", "SameSite=Strict", "Path=/api")
                .doesNotContain("Secure");
    }

    @Test
    void passwortUndCookieStehenNichtImKlartextInDerDatenbank() {
        String hash = Zugriff.alsDienst(() ->
                jdbc.sql("select passwort_hash from person").query(String.class).single());
        assertThat(hash).startsWith("$argon2id$");
        byte[] kennung = Zugriff.alsDienst(() ->
                jdbc.sql("select kennung from sitzung").query(byte[].class).single());
        assertThat(kennung).hasSize(32).isNotEqualTo(verwalter.getValue().getBytes());
    }

    @Test
    void unbekannterNameUndFalschesPasswortSehenGleichAus(CapturedOutput ausgabe) throws Exception {
        String falsch = meldeAn("erika", "geheim-falsch")
                .andExpect(status().isBadRequest())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String unbekannt = meldeAn("niemand-hier", "geheim-falsch")
                .andExpect(status().isBadRequest())
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(unbekannt).isEqualTo(falsch);
        assertThat(ausgabe).doesNotContain("geheim-falsch", "niemand-hier");
    }

    @Test
    void durchprobierenWirdGebremstAuchMitRichtigemPasswort() throws Exception {
        for (int i = 0; i < 5; i++) {
            meldeAn(i % 2 == 0 ? "erika" : "ERIKA", "falsch").andExpect(status().isBadRequest());
        }
        meldeAn("erika", PASSWORT).andExpect(status().isTooManyRequests());
        rufe(verwalter, "GET", "/api/personen", null).andExpect(status().isOk());
    }

    @Test
    void abmeldenBeendetNurDieseSitzungSofort() throws Exception {
        Cookie handy = sitzung(meldeAn("Erika", PASSWORT));

        rufe(handy, "DELETE", "/api/anmeldung", null).andExpect(status().isNoContent());

        rufe(handy, "GET", "/api/personen", null).andExpect(status().isUnauthorized());
        rufe(verwalter, "GET", "/api/personen", null).andExpect(status().isOk());
    }

    @Test
    void sperrenBeendetAlleSitzungenSofort() throws Exception {
        UUID max = legeAn("Max", "NUTZER");
        Cookie sitzung = sitzung(meldeAn("max", VORLAEUFIG));

        rufe(verwalter, "PUT", "/api/personen/" + max + "/sperre", null).andExpect(status().isNoContent());

        rufe(sitzung, "PUT", "/api/ich/passwort", Map.of("bisher", VORLAEUFIG, "neu", PASSWORT))
                .andExpect(status().isUnauthorized());
        meldeAn("max", VORLAEUFIG)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.text").value(Deutsch.lautet(containsString("gesperrt"))));

        rufe(verwalter, "DELETE", "/api/personen/" + max + "/sperre", null).andExpect(status().isNoContent());
        rufe(sitzung, "PUT", "/api/ich/passwort", Map.of("bisher", VORLAEUFIG, "neu", PASSWORT))
                .andExpect(status().isUnauthorized());
        meldeAn("max", VORLAEUFIG).andExpect(status().isNoContent());
    }

    @Test
    void sitzungenLaufenNachDreissigTagenOhneNutzungAb() throws Exception {
        alterDerSitzungen("29 days");
        rufe(verwalter, "GET", "/api/personen", null).andExpect(status().isOk());
        alterDerSitzungen("1 day");
        rufe(verwalter, "GET", "/api/personen", null).andExpect(status().isOk());
        alterDerSitzungen("30 days");
        rufe(verwalter, "GET", "/api/personen", null).andExpect(status().isUnauthorized());
    }

    @Test
    void mitVorlaeufigemPasswortGehtNurDasFestlegenEinesEigenen() throws Exception {
        legeAn("Max", "VERWALTER");
        Cookie max = sitzung(meldeAn("max", VORLAEUFIG));
        rufe(max, "GET", "/api/anmeldung", null)
                .andExpect(jsonPath("$.person.passwortVorlaeufig").value(true))
                .andExpect(jsonPath("$.person.passwortZurueckgesetzt").doesNotExist());
        rufe(max, "GET", "/api/personen", null).andExpect(status().isForbidden());

        rufe(max, "PUT", "/api/ich/passwort", Map.of("bisher", "falsch", "neu", PASSWORT))
                .andExpect(status().isBadRequest());
        rufe(max, "PUT", "/api/ich/passwort", Map.of("bisher", VORLAEUFIG, "neu", VORLAEUFIG))
                .andExpect(status().isBadRequest());
        Cookie neu = sitzung(rufe(max, "PUT", "/api/ich/passwort", Map.of("bisher", VORLAEUFIG, "neu", PASSWORT))
                .andExpect(status().isNoContent()));

        rufe(neu, "GET", "/api/personen", null).andExpect(status().isOk());
        rufe(max, "GET", "/api/personen", null).andExpect(status().isUnauthorized());
        meldeAn("max", VORLAEUFIG).andExpect(status().isBadRequest());
    }

    @Test
    void zuruecksetzenStehtImProtokollUndDiePersonErfaehrtEs() throws Exception {
        UUID max = legeAn("Max", "NUTZER");
        Cookie vorher = sitzung(meldeAn("max", VORLAEUFIG));

        rufe(verwalter, "PUT", "/api/personen/" + max + "/passwort", Map.of("passwort", "noch eins 456"))
                .andExpect(status().isNoContent());

        rufe(vorher, "PUT", "/api/ich/passwort", Map.of("bisher", VORLAEUFIG, "neu", PASSWORT))
                .andExpect(status().isUnauthorized());
        Cookie nachher = sitzung(meldeAn("max", "noch eins 456"));
        rufe(nachher, "GET", "/api/anmeldung", null)
                .andExpect(jsonPath("$.person.passwortVorlaeufig").value(true))
                .andExpect(jsonPath("$.person.passwortZurueckgesetzt.von").value("Erika"))
                .andExpect(jsonPath("$.person.passwortZurueckgesetzt.am").isNotEmpty());
        assertThat(Zugriff.alsPerson(
                        max,
                        () -> jdbc.sql("select art from protokoll order by zeit")
                                .query(String.class)
                                .list()))
                .containsExactly("konto_angelegt", "passwort_zurueckgesetzt");
    }

    @Test
    void nutzerVerwaltenKeineKonten() throws Exception {
        UUID max = legeAn("Max", "NUTZER");
        Cookie sitzung = eigenesPasswort("max");

        rufe(sitzung, "GET", "/api/personen", null).andExpect(status().isForbidden());
        rufe(sitzung, "POST", "/api/personen", konto("Moritz", "VERWALTER")).andExpect(status().isForbidden());
        for (String adresse : List.of("sperre", "passwort")) {
            rufe(sitzung, "PUT", "/api/personen/" + max + "/" + adresse, Map.of("passwort", PASSWORT))
                    .andExpect(status().isForbidden());
        }
        rufe(sitzung, "DELETE", "/api/personen/" + max + "/sperre", null).andExpect(status().isForbidden());
    }

    @Test
    void verwalterSperrtSichNichtSelbstAus() throws Exception {
        UUID erika = id("erika");
        rufe(verwalter, "PUT", "/api/personen/" + erika + "/sperre", null).andExpect(status().isConflict());
        rufe(verwalter, "PUT", "/api/personen/" + erika + "/passwort", Map.of("passwort", PASSWORT))
                .andExpect(status().isConflict());
    }

    @Test
    void dieSpracheGehoertZumKonto() throws Exception {
        legeAn("Max", "NUTZER");
        Cookie max = sitzung(meldeAn("max", VORLAEUFIG));
        rufe(max, "GET", "/api/anmeldung", null)
                .andExpect(jsonPath("$.person.sprache").doesNotExist());

        rufe(max, "PUT", "/api/ich/sprache", Map.of("sprache", "ar")).andExpect(status().isNoContent());
        rufe(verwalter, "PUT", "/api/ich/sprache", Map.of("sprache", "pt-BR")).andExpect(status().isNoContent());
        for (String unsinn : List.of("", "Deutsch", "de; drop")) {
            rufe(max, "PUT", "/api/ich/sprache", Map.of("sprache", unsinn)).andExpect(status().isBadRequest());
        }

        rufe(max, "GET", "/api/anmeldung", null)
                .andExpect(jsonPath("$.person.sprache").value("ar"));
        rufe(verwalter, "GET", "/api/anmeldung", null)
                .andExpect(jsonPath("$.person.sprache").value("pt-BR"));
    }

    @Test
    void ungueltigeAngabenWerdenErklaert() throws Exception {
        legeAn("Max", "NUTZER");
        rufe(verwalter, "POST", "/api/personen", konto("MAX", "NUTZER"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.text").value(Deutsch.lautet(containsString("Anmeldename"))));
        rufe(verwalter, "POST", "/api/personen", konto(" ", "NUTZER")).andExpect(status().isBadRequest());
        rufe(verwalter, "POST", "/api/personen", Map.of("name", "A", "anmeldename", "a", "passwort", PASSWORT))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.text").value(Deutsch.lautet(containsString("Rolle"))));
        rufe(
                        verwalter,
                        "POST",
                        "/api/personen",
                        Map.of("name", "A", "anmeldename", "a", "rolle", "NUTZER", "passwort", "kurz"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.text")
                        .value(Deutsch.lautet(equalTo("Das Passwort braucht mindestens 10 Zeichen."))));
        rufe(verwalter, "PUT", "/api/personen/" + UUID.randomUUID() + "/sperre", null)
                .andExpect(status().isNotFound());

        rufe(verwalter, "GET", "/api/personen", null)
                .andExpect(jsonPath("$[*].anmeldename").value(containsInAnyOrder("Erika", "Max")))
                .andExpect(jsonPath("$[0].passwortHash").doesNotExist());
    }

    @Test
    void anfragenLaufenMitDenRechtenDerPerson() throws Exception {
        UUID max = legeAn("Max", "NUTZER");
        rufe(eigenesPasswort("max"), "GET", "/api/beispiel/ich", null)
                .andExpect(content().string("wm_person " + max));
    }

    /** Als Besitzer der Datenbank, denn Protokolleinträge löscht die Anwendung nie. */
    private void leereKonten() {
        JdbcClient.create(new DriverManagerDataSource(
                        datenbank.getJdbcUrl(), datenbank.getUsername(), datenbank.getPassword()))
                .sql("truncate person cascade")
                .update();
    }

    private void alterDerSitzungen(String alter) {
        Zugriff.alsDienst(() -> jdbc.sql("update sitzung set genutzt_am = now() - ?::interval")
                .param(alter)
                .update());
    }

    private Cookie eigenesPasswort(String anmeldename) throws Exception {
        Cookie vorlaeufig = sitzung(meldeAn(anmeldename, VORLAEUFIG));
        return sitzung(rufe(vorlaeufig, "PUT", "/api/ich/passwort", Map.of("bisher", VORLAEUFIG, "neu", PASSWORT)));
    }

    private UUID legeAn(String name, String rolle) throws Exception {
        rufe(verwalter, "POST", "/api/personen", konto(name, rolle)).andExpect(status().isNoContent());
        return id(name);
    }

    private UUID id(String anmeldename) {
        return Zugriff.alsDienst(() -> jdbc.sql("select id from person where lower(anmeldename) = lower(?)")
                .param(anmeldename)
                .query(UUID.class)
                .single());
    }

    private static Map<String, String> erstesKonto(String name) {
        return Map.of("name", name, "anmeldename", name, "passwort", PASSWORT);
    }

    private static Map<String, String> konto(String name, String rolle) {
        return Map.of("name", name, "anmeldename", name, "passwort", VORLAEUFIG, "rolle", rolle);
    }

    private ResultActions meldeAn(String anmeldename, String passwort) throws Exception {
        return rufe(null, "POST", "/api/anmeldung", Map.of("anmeldename", anmeldename, "passwort", passwort));
    }

    private ResultActions rufe(Cookie sitzung, String methode, String adresse, Object inhalt) throws Exception {
        MockHttpServletRequestBuilder anfrage =
                request(HttpMethod.valueOf(methode), adresse).with(csrf());
        if (sitzung != null) {
            anfrage.cookie(sitzung);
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
