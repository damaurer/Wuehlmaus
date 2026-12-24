package io.github.damaurer.wuehlmaus.personen;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

/** Das erste Konto legt nur an, wer am Gerät einen Code geholt hat. */
@SpringBootTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
@Import(Datenbankcontainer.class)
class ErsteinrichtungTest {

    private static final String PASSWORT = "ganz langes Passwort";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper json;

    @Autowired
    private PostgreSQLContainer datenbank;

    @BeforeEach
    void leereKonten() {
        // Als Besitzer der Datenbank, denn Protokolleinträge löscht die Anwendung nie.
        JdbcClient.create(new DriverManagerDataSource(
                        datenbank.getJdbcUrl(), datenbank.getUsername(), datenbank.getPassword()))
                .sql("truncate person, einrichtungscode cascade")
                .update();
    }

    @Test
    void derCodeVomGeraetOeffnetDieErsteinrichtungGenauEinmal(CapturedOutput protokolldatei) throws Exception {
        Befehlsaufruf befehl = Befehlsaufruf.von(Einrichtungsbefehl.NAME, "", datenbank);
        assertThat(befehl.status()).as(befehl.ausgabe()).isZero();
        Matcher zeile = Pattern.compile("Einrichtungscode: +(\\S+)").matcher(befehl.ausgabe());
        assertThat(zeile.find()).as(befehl.ausgabe()).isTrue();
        String code = zeile.group(1);
        assertThat(code).matches("([a-z2-9]{4}-){3}[a-z2-9]{4}");

        assertThat(gespeichert()).isNotEmpty().doesNotContain(code, code.replace("-", ""));
        String stand = mockMvc.perform(get("/api/anmeldung"))
                .andExpect(jsonPath("$.eingerichtet").value(false))
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(stand).doesNotContain(code);
        String abgelehnt = richteEin(code, "Erika", "kurz")
                .andExpect(status().isBadRequest())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(abgelehnt).contains("konto.fehler.passwortZuKurz").doesNotContain(code);

        richteEin(code, "Erika", PASSWORT)
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        assertThat(gespeichert()).isEmpty();
        richteEin(code, "Gast", PASSWORT).andExpect(status().isConflict());
        assertThat(konten()).containsExactly("Erika");
        assertThat(protokolldatei).doesNotContain(code);

        Befehlsaufruf danach = Befehlsaufruf.von(Einrichtungsbefehl.NAME, "", datenbank);
        assertThat(danach.status()).isEqualTo(1);
        assertThat(danach.ausgabe()).contains("schon eingerichtet").doesNotContain("Einrichtungscode:");
        assertThat(gespeichert()).isEmpty();
    }

    @Test
    void ohneGueltigenCodeEntstehtKeinKonto() throws Exception {
        lehntAb("abcd-efgh-jkmn-pqrs");
        String ersetzt = Testeinrichtung.code(jdbc);
        String abgelaufen = Testeinrichtung.code(jdbc);
        lehntAb(null);
        lehntAb("");
        lehntAb(ersetzt);

        Zugriff.alsDienst(() ->
                jdbc.sql("update einrichtungscode set gueltig_bis = now()").update());
        lehntAb(abgelaufen);

        String benutzt = Testeinrichtung.code(jdbc);
        richteEin(benutzt, "Erika", PASSWORT).andExpect(status().isNoContent());
        leereKonten();
        lehntAb(benutzt);
    }

    @Test
    void derCodeGiltHoechstensEineHalbeStunde() {
        Testeinrichtung.code(jdbc);
        assertThat(Zugriff.alsDienst(() -> jdbc.sql(
                                "select gueltig_bis between now() + interval '29 min' and now() + interval '30 min' from einrichtungscode")
                        .query(Boolean.class)
                        .single()))
                .isTrue();
    }

    @Test
    void grossschreibungUndStricheSindEgal() throws Exception {
        String code = Testeinrichtung.code(jdbc);
        richteEin(" " + code.replace("-", " ").toUpperCase(Locale.ROOT) + " ", "Erika", PASSWORT)
                .andExpect(status().isNoContent());
    }

    @Test
    void durchprobierenWirdGebremstBisEsEinenNeuenCodeGibt() throws Exception {
        String code = Testeinrichtung.code(jdbc);
        for (int i = 0; i < 5; i++) {
            lehntAb("geraten-" + i);
        }
        richteEin(code, "Erika", PASSWORT).andExpect(status().isTooManyRequests());
        assertThat(konten()).isEmpty();

        richteEin(Testeinrichtung.code(jdbc), "Erika", PASSWORT).andExpect(status().isNoContent());
    }

    @Test
    void beiGleichzeitigenVersuchenGewinntEiner() throws Exception {
        String code = Testeinrichtung.code(jdbc);
        try (var arbeiter = Executors.newFixedThreadPool(4)) {
            List<Callable<Integer>> versuche = Stream.of("a", "b", "c", "d")
                    .map(name -> (Callable<Integer>) () -> richteEin(code, name, PASSWORT)
                            .andReturn()
                            .getResponse()
                            .getStatus())
                    .toList();
            List<Integer> antworten =
                    arbeiter.invokeAll(versuche).stream().map(Future::resultNow).toList();
            assertThat(antworten)
                    .containsOnlyOnce(204)
                    .allMatch(status -> status == 204 || status == 409 || status == 400);
        }
        assertThat(konten()).hasSize(1);
    }

    private void lehntAb(@Nullable String code) throws Exception {
        richteEin(code, "Fremd", PASSWORT)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.text").value(Deutsch.lautet(containsString("Einrichtungscode"))));
        assertThat(konten()).isEmpty();
    }

    private ResultActions richteEin(@Nullable String code, String name, String passwort) throws Exception {
        Map<String, @Nullable String> konto =
                new HashMap<>(Map.of("name", name, "anmeldename", name, "passwort", passwort));
        konto.put("code", code);
        return mockMvc.perform(post("/api/anmeldung/ersteinrichtung")
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(konto)));
    }

    private List<String> konten() {
        return Zugriff.alsDienst(
                () -> jdbc.sql("select name from person").query(String.class).list());
    }

    private String gespeichert() {
        return Zugriff.alsDienst(() -> jdbc.sql("select coalesce(string_agg(e::text, ''), '') from einrichtungscode e")
                .query(String.class)
                .single());
    }
}
