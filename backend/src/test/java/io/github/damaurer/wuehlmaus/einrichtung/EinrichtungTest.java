package io.github.damaurer.wuehlmaus.einrichtung;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.personen.Person;
import io.github.damaurer.wuehlmaus.personen.Testanmeldung;
import io.github.damaurer.wuehlmaus.personen.Testeinrichtung;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Der Ablauf nach dem ersten Konto. In den Tests fehlt der Hauptschlüssel, am Gerät ist also etwas offen. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class EinrichtungTest {

    private static final String PASSWORT = "ganz langes Passwort";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PostgreSQLContainer datenbank;

    @BeforeEach
    void leereInstallation() {
        // Als Besitzer der Datenbank, denn Protokolleinträge löscht die Anwendung nie.
        JdbcClient.create(new DriverManagerDataSource(
                        datenbank.getJdbcUrl(), datenbank.getUsername(), datenbank.getPassword()))
                .sql("truncate person, einrichtungscode, einstellung cascade")
                .update();
    }

    @Test
    void nachDemErstenKontoLaeuftSieBisZumAbschluss() throws Exception {
        Cookie erika = legeErstesKontoAn();
        laeuft(erika, true);
        schritt(erika, "GERAET", false, false);
        schritt(erika, "LLM", false, false);
        schritt(erika, "PERSONEN", false, false);
        schritt(erika, "SICHERUNG", false, false);

        // Hier fehlt etwas, bestätigen lässt es sich deshalb nicht.
        sende(erika, "GERAET/bestaetigung", 409);
        sende(erika, "LLM/bestaetigung", 409);
        schritt(erika, "LLM", false, false);
        sende(erika, "GERAET/ueberspringen", 204);
        sende(erika, "LLM/ueberspringen", 204);
        schritt(erika, "GERAET", false, true);
        schritt(erika, "LLM", false, true);

        // Wer allein lebt, legt kein weiteres Konto an.
        sende(erika, "PERSONEN/bestaetigung", 204);
        schritt(erika, "PERSONEN", true, true);

        laeuft(erika, true);
        sende(erika, "abschluss", 204);
        laeuft(erika, false);
        schritt(erika, "LLM", false, true);
    }

    @Test
    void wasInDenEinstellungenGeschiehtErledigtDenSchritt() throws Exception {
        Cookie erika = legeErstesKontoAn();
        sende(erika, "LLM/ueberspringen", 204);
        mockMvc.perform(put("/api/llm")
                        .cookie(erika)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"adresse": "127.0.0.1:1", "modell": "probe", "ausserhalbBestaetigt": false}"""))
                .andExpect(status().isNoContent());
        schritt(erika, "LLM", true, true);
        mockMvc.perform(delete("/api/llm").cookie(erika).with(csrf())).andExpect(status().isNoContent());
        schritt(erika, "LLM", false, true);

        legePersonAn(erika, "max", "NUTZER");
        schritt(erika, "PERSONEN", true, false);
    }

    @Test
    void eineAeltereInstallationLandetNichtDarin() throws Exception {
        Cookie erika = legeErstesKontoAn();
        Zugriff.alsDienst(() -> jdbc.sql("delete from einstellung").update());

        laeuft(erika, false);
        schritt(erika, "LLM", false, false);
        // Auch wenn jemand die Einrichtung dort öffnet und benutzt
        sende(erika, "LLM/ueberspringen", 204);
        schritt(erika, "LLM", false, true);
        laeuft(erika, false);
        sende(erika, "abschluss", 204);
        laeuft(erika, false);
    }

    @Test
    void nurDerVerwalterSiehtSieUndNurMitEigenemPasswort() throws Exception {
        Cookie erika = legeErstesKontoAn();
        legePersonAn(erika, "max", "NUTZER");
        legePersonAn(erika, "lina", "VERWALTER");
        for (String anmeldename : List.of("max", "lina")) {
            Cookie vorlaeufig = meldeAn(anmeldename);
            laeuft(vorlaeufig, false);
            verboten(vorlaeufig);
        }
        Zugriff.alsDienst(
                () -> jdbc.sql("update person set passwort_vorlaeufig = false").update());
        laeuft(meldeAn("max"), false);
        verboten(meldeAn("max"));
        laeuft(meldeAn("lina"), true);
        laeuft(erika, true);
        schritt(erika, "GERAET", false, false);
    }

    @Test
    void ohneAnmeldungIstSieNichtErreichbar() throws Exception {
        legeErstesKontoAn();
        for (var aufruf : aufrufe()) {
            mockMvc.perform(MockMvcRequestBuilders.request(aufruf.methode(), aufruf.adresse())
                            .with(csrf()))
                    .andExpect(status().isUnauthorized());
        }
    }

    private record Aufruf(HttpMethod methode, String adresse) {}

    private static List<Aufruf> aufrufe() {
        return List.of(
                new Aufruf(HttpMethod.GET, "/api/einrichtung"),
                new Aufruf(HttpMethod.GET, "/api/einrichtung/geraet"),
                new Aufruf(HttpMethod.POST, "/api/einrichtung/LLM/ueberspringen"),
                new Aufruf(HttpMethod.POST, "/api/einrichtung/PERSONEN/bestaetigung"),
                new Aufruf(HttpMethod.POST, "/api/einrichtung/abschluss"));
    }

    private void verboten(Cookie sitzung) throws Exception {
        for (var aufruf : aufrufe()) {
            mockMvc.perform(MockMvcRequestBuilders.request(aufruf.methode(), aufruf.adresse())
                            .cookie(sitzung)
                            .with(csrf()))
                    .andExpect(status().isForbidden());
        }
    }

    private Cookie legeErstesKontoAn() throws Exception {
        return mockMvc.perform(post("/api/anmeldung/ersteinrichtung")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"code": "%s", "name": "Erika", "anmeldename": "erika", "passwort": "%s"}""".formatted(Testeinrichtung.code(jdbc), PASSWORT)))
                .andExpect(status().isNoContent())
                .andReturn()
                .getResponse()
                .getCookie("wuehlmaus_sitzung");
    }

    private void legePersonAn(Cookie verwalter, String name, String rolle) throws Exception {
        mockMvc.perform(post("/api/personen")
                        .cookie(verwalter)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "%s", "anmeldename": "%s", "passwort": "%s", "rolle": "%s"}""".formatted(name, name, PASSWORT, rolle)))
                .andExpect(status().is2xxSuccessful());
    }

    private Cookie meldeAn(String anmeldename) throws Exception {
        return mockMvc.perform(post("/api/anmeldung")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"anmeldename": "%s", "passwort": "%s"}""".formatted(anmeldename, PASSWORT)))
                .andExpect(status().isNoContent())
                .andReturn()
                .getResponse()
                .getCookie("wuehlmaus_sitzung");
    }

    private void laeuft(Cookie sitzung, boolean erwartet) throws Exception {
        mockMvc.perform(get("/api/anmeldung").cookie(sitzung))
                .andExpect(jsonPath("$.einrichtungLaeuft").value(erwartet));
    }

    private void schritt(Cookie sitzung, String art, boolean erledigt, boolean bearbeitet) throws Exception {
        mockMvc.perform(get("/api/einrichtung").cookie(sitzung))
                .andExpect(status().isOk())
                .andExpect(
                        jsonPath("$.schritte[?(@.art == '%s')].erledigt", art).value(erledigt))
                .andExpect(
                        jsonPath("$.schritte[?(@.art == '%s')].bearbeitet", art).value(bearbeitet));
    }

    private void sende(Cookie sitzung, String wohin, int erwartet) throws Exception {
        mockMvc.perform(post("/api/einrichtung/" + wohin).cookie(sitzung).with(csrf()))
                .andExpect(status().is(erwartet));
    }

    @Test
    void dieSchritteStehenInFesterReihenfolge() throws Exception {
        String antwort = mockMvc.perform(get("/api/einrichtung")
                        .with(Testanmeldung.angemeldet(UUID.randomUUID(), Person.Rolle.VERWALTER)))
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(antwort).containsSubsequence("GERAET", "LLM", "PERSONEN", "SICHERUNG");
    }
}
