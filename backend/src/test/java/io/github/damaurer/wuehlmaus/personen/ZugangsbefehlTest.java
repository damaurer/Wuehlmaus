package io.github.damaurer.wuehlmaus.personen;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.WuehlmausAnwendung;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import jakarta.servlet.http.Cookie;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

/** Startet den Befehl wie im Betrieb als eigenen Prozess neben der laufenden Anwendung. */
@SpringBootTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
@Import(Datenbankcontainer.class)
class ZugangsbefehlTest {

    private record Ergebnis(int status, String ausgabe) {

        String passwort() {
            Matcher passwort = Pattern.compile("Vorläufiges Passwort: +(\\S+)").matcher(ausgabe);
            assertThat(passwort.find()).as(ausgabe).isTrue();
            return passwort.group(1);
        }
    }

    private static final String PASSWORT = "ganz langes Passwort";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper json;

    @Autowired
    private PostgreSQLContainer datenbank;

    @Autowired
    private ApplicationContext kontext;

    @BeforeEach
    void leereKonten() {
        // Als Besitzer der Datenbank, denn Protokolleinträge löscht die Anwendung nie.
        JdbcClient.create(new DriverManagerDataSource(
                        datenbank.getJdbcUrl(), datenbank.getUsername(), datenbank.getPassword()))
                .sql("truncate person cascade")
                .update();
    }

    @Test
    void derAusgesperrteEinzigeVerwalterKommtWiederHinein(CapturedOutput protokolldatei) throws Exception {
        Cookie alt = richteEin();
        rufe(
                        alt,
                        "POST",
                        "/api/personen",
                        Map.of("name", "Max", "anmeldename", "max", "passwort", PASSWORT, "rolle", "NUTZER"))
                .andExpect(status().isNoContent());
        Cookie max = sitzung(meldeAn("max", PASSWORT));
        dienst("update person set aktiv = false where anmeldename = 'erika'");
        for (int i = 0; i < 5; i++) {
            meldeAn("erika", "falsch geraten").andExpect(status().isBadRequest());
        }
        meldeAn("erika", PASSWORT).andExpect(status().isTooManyRequests());
        String vorher = stand();

        Ergebnis ergebnis = fuehreAus("1\n");

        assertThat(ergebnis.status()).as(ergebnis.ausgabe()).isZero();
        assertThat(ergebnis.ausgabe())
                .contains("1  Erika, Anmeldename: erika (gesperrt)")
                .doesNotContain("max");
        String passwort = ergebnis.passwort();
        assertThat(passwort).matches("([a-z2-9]{4}-){3}[a-z2-9]{4}");
        assertThat(ergebnis.ausgabe()).containsOnlyOnce(passwort);

        rufe(alt, "GET", "/api/personen", null).andExpect(status().isUnauthorized());
        meldeAn("erika", PASSWORT).andExpect(status().isBadRequest());
        Cookie neu = sitzung(meldeAn("erika", passwort).andExpect(status().isNoContent()));
        rufe(neu, "GET", "/api/personen", null).andExpect(status().isForbidden());
        rufe(neu, "GET", "/api/anmeldung", null)
                .andExpect(jsonPath("$.person.passwortVorlaeufig").value(true))
                .andExpect(jsonPath("$.person.passwortZurueckgesetzt.am").isNotEmpty())
                .andExpect(jsonPath("$.person.passwortZurueckgesetzt.von").doesNotExist());
        Cookie eigenes =
                sitzung(rufe(neu, "PUT", "/api/ich/passwort", Map.of("bisher", passwort, "neu", "ein eigenes 123"))
                        .andExpect(status().isNoContent()));
        rufe(eigenes, "GET", "/api/personen", null).andExpect(status().isOk());

        assertThat(stand()).isEqualTo(vorher);
        rufe(max, "GET", "/api/anmeldung", null)
                .andExpect(jsonPath("$.person.name").value("Max"));
        assertThat(Zugriff.alsDienst(() -> jdbc.sql("""
                                select art from protokoll
                                 where person_id is null and betroffene_person_id is not null order by art
                                """).query(String.class).list()))
                .containsExactly("konto_entsperrt", "passwort_zurueckgesetzt");
        String protokoll = Zugriff.alsDienst(() -> jdbc.sql("select string_agg(p::text, '') from protokoll p")
                .query(String.class)
                .single());
        assertThat(protokoll).doesNotContain(passwort);
        assertThat(protokolldatei).doesNotContain(passwort);
    }

    @Test
    void ohneGueltigeWahlBleibtAllesWieEsWar() throws Exception {
        Cookie erika = richteEin();
        for (String eingabe : List.of("", "\n", "0\n", "2\n", "erika\n")) {
            Ergebnis ergebnis = fuehreAus(eingabe);
            assertThat(ergebnis.status()).isEqualTo(1);
            assertThat(ergebnis.ausgabe()).contains("Es ist nichts geändert.");
        }
        rufe(erika, "GET", "/api/personen", null).andExpect(status().isOk());
        meldeAn("erika", PASSWORT).andExpect(status().isNoContent());
    }

    @Test
    void ohneKontoVerweistErAufDieErsteinrichtung() throws Exception {
        Ergebnis ergebnis = fuehreAus("1\n");
        assertThat(ergebnis.status()).isEqualTo(1);
        assertThat(ergebnis.ausgabe()).contains("Es gibt noch kein Konto.");
    }

    @Test
    void dieLaufendeAnwendungKenntDenBefehlNicht() {
        assertThat(kontext.getBeansOfType(Zugangsbefehl.class)).isEmpty();
    }

    /** Was der Befehl nicht anfassen darf: andere Konten, Dokumente und Einstellungen. */
    private String stand() {
        return Zugriff.alsDienst(() -> jdbc.sql("""
                        select concat_ws('|',
                          (select string_agg(p::text, ',' order by id) from person p where anmeldename <> 'erika'),
                          (select p.id || p.name || p.rolle from person p where anmeldename = 'erika'),
                          (select string_agg(d::text, ',' order by id) from dokument d),
                          (select string_agg(e::text, ',' order by schluessel) from einstellung e))
                        """).query(String.class).single());
    }

    private Ergebnis fuehreAus(String eingabe) throws IOException, InterruptedException {
        var befehl = new ProcessBuilder(
                        Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                        "-Dstdout.encoding=UTF-8",
                        "-cp",
                        System.getProperty("java.class.path"),
                        WuehlmausAnwendung.class.getName(),
                        Zugangsbefehl.NAME)
                .redirectErrorStream(true);
        befehl.environment()
                .putAll(Map.of(
                        "SPRING_DATASOURCE_URL", datenbank.getJdbcUrl(),
                        "SPRING_DATASOURCE_USERNAME", datenbank.getUsername(),
                        "SPRING_DATASOURCE_PASSWORD", datenbank.getPassword()));
        Process prozess = befehl.start();
        try (var ein = prozess.getOutputStream()) {
            ein.write(eingabe.getBytes(StandardCharsets.UTF_8));
        }
        String ausgabe = new String(prozess.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        return new Ergebnis(prozess.waitFor(), ausgabe);
    }

    private void dienst(String befehl) {
        Zugriff.alsDienst(() -> jdbc.sql(befehl).update());
    }

    private Cookie richteEin() throws Exception {
        return sitzung(rufe(
                        null,
                        "POST",
                        "/api/anmeldung/ersteinrichtung",
                        Map.of("name", "Erika", "anmeldename", "erika", "passwort", PASSWORT))
                .andExpect(status().isNoContent()));
    }

    private ResultActions meldeAn(String anmeldename, String passwort) throws Exception {
        return rufe(null, "POST", "/api/anmeldung", Map.of("anmeldename", anmeldename, "passwort", passwort));
    }

    private ResultActions rufe(Cookie sitzung, String methode, String adresse, Object inhalt) throws Exception {
        var anfrage = request(HttpMethod.valueOf(methode), adresse).with(csrf());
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
