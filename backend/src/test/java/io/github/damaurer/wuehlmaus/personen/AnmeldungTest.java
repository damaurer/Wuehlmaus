package io.github.damaurer.wuehlmaus.personen;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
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
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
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

    @Autowired
    private TransactionTemplate transaktion;

    private Cookie verwalter;

    @BeforeEach
    void richteEin() throws Exception {
        Testeinrichtung.leereKonten(datenbank);
        verwalter = sitzung(
                rufe(null, "POST", "/api/anmeldung/ersteinrichtung", erstesKonto("Erika", Testeinrichtung.code(jdbc)))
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

        rufe(null, "POST", "/api/anmeldung/ersteinrichtung", erstesKonto("Gast", "egal"))
                .andExpect(status().isConflict());
    }

    @Test
    void ohneAnmeldedienstGibtEsNichtsDavon() throws Exception {
        rufe(null, "GET", "/api/anmeldung", null)
                .andExpect(jsonPath("$.anbieter").doesNotExist());
        rufe(verwalter, "GET", "/api/anmeldung", null)
                .andExpect(jsonPath("$.anbieter").doesNotExist());
        for (String adresse : List.of("/api/anmeldung/anbieter", "/api/anmeldung/anbieter/antwort?state=a&code=b")) {
            rufe(null, "GET", adresse, null).andExpect(status().isUnauthorized());
            rufe(verwalter, "GET", adresse, null).andExpect(status().isNotFound());
        }
        rufe(verwalter, "POST", "/api/ich/anbieter", Map.of("passwort", PASSWORT))
                .andExpect(status().isNotFound());
        assertThat(rufe(verwalter, "GET", "/api/zustand", null)
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .doesNotContain("anbieter");
        assertThat(rufe(verwalter, "DELETE", "/api/anmeldung", null)
                        .andReturn()
                        .getResponse()
                        .getHeaders("Set-Cookie"))
                .noneMatch(cookie -> cookie.contains("abgemeldet"));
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
    void eineNeueRolleGiltSofortAuchInOffenenSitzungen() throws Exception {
        UUID max = legeAn("Max", "NUTZER");
        Cookie sitzung = eigenesPasswort("max");
        rufe(sitzung, "GET", "/api/personen", null).andExpect(status().isForbidden());

        setzeRolle(verwalter, max, "VERWALTER").andExpect(status().isNoContent());
        rufe(sitzung, "GET", "/api/personen", null).andExpect(status().isOk());
        rufe(sitzung, "GET", "/api/anmeldung", null)
                .andExpect(jsonPath("$.person.rolle").value("VERWALTER"));

        setzeRolle(verwalter, max, "NUTZER").andExpect(status().isNoContent());
        rufe(sitzung, "GET", "/api/personen", null).andExpect(status().isForbidden());
        setzeRolle(sitzung, id("erika"), "NUTZER").andExpect(status().isForbidden());
        rufe(sitzung, "GET", "/api/anmeldung", null)
                .andExpect(jsonPath("$.person.rolle").value("NUTZER"));
    }

    @Test
    void neueRollenStehenImProtokoll() throws Exception {
        UUID max = legeAn("Max", "NUTZER");
        for (String rolle : List.of("VERWALTER", "VERWALTER", "NUTZER")) {
            setzeRolle(verwalter, max, rolle).andExpect(status().isNoContent());
        }

        assertThat(Zugriff.alsPerson(
                        max, () -> jdbc.sql("""
                                        select person_id || ' ' || (vorher ->> 'rolle') || ' ' || (nachher ->> 'rolle')
                                          from protokoll where art = 'rolle_geaendert' and betroffene_person_id = ?
                                         order by zeit
                                        """).param(max).query(String.class).list()))
                .containsExactly(id("erika") + " nutzer verwalter", id("erika") + " verwalter nutzer");
    }

    @Test
    void verwalterDieSichGleichzeitigEntmachtenLassenEinenUebrig() throws Exception {
        UUID erika = id("erika");
        UUID max = legeAn("Max", "VERWALTER");
        Cookie sitzung = eigenesPasswort("max");
        // Beide Anfragen gelten schon als die eines Verwalters und warten dann auf dieselbe Sperre.
        for (String maxTut : List.of("rolle", "sperre")) {
            try (var arbeiter = Executors.newFixedThreadPool(2)) {
                List<Future<Integer>> antworten = new ArrayList<>();
                Zugriff.alsDienst(() -> transaktion.execute(status -> {
                    jdbc.sql("lock table person in share row exclusive mode").update();
                    antworten.add(arbeiter.submit(() -> antwort(setzeRolle(verwalter, max, "NUTZER"))));
                    antworten.add(arbeiter.submit(() -> antwort(
                            rufe(sitzung, "PUT", "/api/personen/" + erika + "/" + maxTut, Map.of("rolle", "NUTZER")))));
                    await().atMost(Duration.ofSeconds(20)).until(() -> wartendeAufPerson() == 2);
                    return null;
                }));
                assertThat(List.of(antworten.get(0).get(), antworten.get(1).get()))
                        .containsExactlyInAnyOrder(204, 403);
            }
            assertThat(verwalterMitZugang()).isEqualTo(1);
            Zugriff.alsDienst(() -> jdbc.sql("update person set rolle = 'verwalter', aktiv = true")
                    .update());
            verwalter = sitzung(meldeAn("erika", PASSWORT));
        }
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
        for (UUID wen : List.of(max, id("erika"))) {
            setzeRolle(sitzung, wen, "VERWALTER").andExpect(status().isForbidden());
            setzeRolle(sitzung, wen, "NUTZER").andExpect(status().isForbidden());
        }
        assertThat(verwalterMitZugang()).isEqualTo(1);
    }

    @Test
    void verwalterSperrtSichNichtSelbstAus() throws Exception {
        UUID erika = id("erika");
        rufe(verwalter, "PUT", "/api/personen/" + erika + "/sperre", null).andExpect(status().isConflict());
        setzeRolle(verwalter, erika, "NUTZER").andExpect(status().isConflict());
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
        UUID max = legeAn("Max", "NUTZER");
        rufe(verwalter, "PUT", "/api/personen/" + max + "/rolle", Map.of())
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.text").value(Deutsch.lautet(containsString("Rolle"))));
        setzeRolle(verwalter, max, "KOENIG").andExpect(status().isBadRequest());
        setzeRolle(verwalter, UUID.randomUUID(), "NUTZER").andExpect(status().isNotFound());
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

    private ResultActions setzeRolle(Cookie sitzung, UUID person, String rolle) throws Exception {
        return rufe(sitzung, "PUT", "/api/personen/" + person + "/rolle", Map.of("rolle", rolle));
    }

    private static int antwort(ResultActions antwort) {
        return antwort.andReturn().getResponse().getStatus();
    }

    private int verwalterMitZugang() {
        return Zugriff.alsDienst(() -> jdbc.sql("select count(*) from person where rolle = 'verwalter' and aktiv")
                .query(Integer.class)
                .single());
    }

    private int wartendeAufPerson() {
        return jdbc.sql("select count(*) from pg_locks where relation = 'person'::regclass and not granted")
                .query(Integer.class)
                .single();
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

    private static Map<String, String> erstesKonto(String name, String code) {
        return Map.of("code", code, "name", name, "anmeldename", name, "passwort", PASSWORT);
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
