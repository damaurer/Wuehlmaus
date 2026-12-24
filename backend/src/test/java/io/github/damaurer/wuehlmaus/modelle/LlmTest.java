package io.github.damaurer.wuehlmaus.modelle;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.modelle.Llm.Zustand;
import io.github.damaurer.wuehlmaus.personen.Person;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(properties = "wuehlmaus.llm.nachsehen=200ms")
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class LlmTest {

    private static final String GEHEIM = "sk-ganz-geheim";

    @TempDir
    private static Path ordner;

    @DynamicPropertySource
    static void hauptschluessel(DynamicPropertyRegistry angaben) throws IOException {
        Path datei = Files.writeString(ordner.resolve("hauptschluessel"), "1:" + "A".repeat(43) + "=");
        angaben.add("wuehlmaus.hauptschluessel", datei::toString);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private Llm llm;

    @Autowired
    private JdbcClient jdbc;

    private final JsonMapper json = new JsonMapper();
    private RequestPostProcessor verwalter;
    private LlmAttrappe server;

    @BeforeEach
    void starte() throws IOException {
        var id = Zugriff.alsDienst(() -> {
            jdbc.sql("delete from einstellung").update();
            jdbc.sql("delete from zugang").update();
            return jdbc.sql("""
                            insert into person (anmeldename, name, passwort_hash, rolle)
                            values (uuidv7()::text, 'Probe', '', 'verwalter') returning id
                            """).query(java.util.UUID.class).single();
        });
        verwalter = angemeldet(id, Person.Rolle.VERWALTER);
        llm.neuEingestellt();
        warteAuf(Zustand.NICHT_EINGESTELLT);
        server = new LlmAttrappe();
    }

    @AfterEach
    void beende() {
        server.close();
    }

    @Test
    void nachDemEinstellenLaeuftDerTestUndDasLlmIstBereit() throws Exception {
        assertThatThrownBy(llm::modell)
                .isInstanceOfSatisfying(
                        LlmNichtBereit.class,
                        e -> assertThat(Deutsch.von(e.text())).contains("noch kein LLM"));
        assertThat(llm.hinweis()).isEmpty();

        stelleEin(server.adresse().toString(), GEHEIM, false).andExpect(status().isNoContent());
        warteAuf(Zustand.BEREIT);

        assertThat(llm.bereit()).isTrue();
        assertThat(llm.modell().call("Hallo")).contains("Bereit");
        assertThat(server.anmeldungen).containsOnly("Bearer " + GEHEIM);
        frage(get("/api/llm"), verwalter)
                .andExpect(jsonPath("$.angaben.schluesselHinterlegt").value(true))
                .andExpect(jsonPath("$.schritte.length()").value(4))
                .andExpect(jsonPath("$.getestetAm").exists())
                .andExpect(content().string(not(containsString(GEHEIM))));
        String gespeichert = Zugriff.alsDienst(
                () -> jdbc.sql("select string_agg(e::text, '') || (select string_agg(p::text, '') from protokoll p)"
                                + " from einstellung e")
                        .query(String.class)
                        .single());
        assertThat(gespeichert).contains("llm_eingestellt").doesNotContain(GEHEIM);
    }

    @Test
    void einAusfallIstEinHinweisUndDanachGehtEsVonSelbstWeiter() throws Exception {
        String adresse = server.adresse().toString();
        int port = server.port();
        stelleEin(adresse, null, false);
        warteAuf(Zustand.BEREIT);

        server.close();
        warteAuf(Zustand.NICHT_BEREIT);

        assertThat(llm.bereit()).isFalse();
        assertThatThrownBy(llm::modell)
                .isInstanceOfSatisfying(
                        LlmNichtBereit.class,
                        e -> assertThat(Deutsch.von(e.text())).contains("nicht zu gebrauchen"));
        frage(get("/api/zustand"), angemeldet())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bereit").value(true))
                .andExpect(
                        jsonPath("$.hinweise").value(hasItem(Deutsch.lautet(containsString("kein LLM erreichbar")))));

        server = new LlmAttrappe(port);
        warteAuf(Zustand.BEREIT);
        assertThat(llm.hinweis()).isEmpty();
    }

    @Test
    void warDerServerBeimEinstellenAusFolgtDerTestSpaeter() throws Exception {
        int port = server.port();
        String adresse = server.adresse().toString();
        server.close();
        stelleEin(adresse, null, false).andExpect(status().isNoContent());
        warteAuf(Zustand.NICHT_BEREIT);

        server = new LlmAttrappe(port);
        warteAuf(Zustand.BEREIT);
    }

    @Test
    void einFalschesModellIstNichtBereitBisEinNeuerTestGelingt() throws Exception {
        server.modell = "anderes";
        stelleEin(server.adresse().toString(), null, false);
        warteAuf(Zustand.NICHT_BEREIT);
        assertThat(llm.hinweis())
                .hasValueSatisfying(text -> assertThat(Deutsch.von(text)).contains("Er nennt: anderes."));

        server.modell = "probe";
        frage(post("/api/llm/test").with(csrf()), verwalter).andExpect(status().isNoContent());
        warteAuf(Zustand.BEREIT);
    }

    @Test
    void ausserhalbDesHeimnetzesBrauchtEsEineBestaetigung() throws Exception {
        stelleEin("https://192.0.2.1", null, false)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.text").value(Deutsch.lautet(containsString("außerhalb deines Heimnetzes"))));
        frage(get("/api/llm"), verwalter)
                .andExpect(jsonPath("$.zustand").value("NICHT_EINGESTELLT"))
                .andExpect(jsonPath("$.angaben").doesNotExist());

        stelleEin("https://192.0.2.1", null, true).andExpect(status().isNoContent());
        frage(get("/api/llm"), verwalter)
                .andExpect(jsonPath("$.angaben.ausserhalbBestaetigt").value(true));
    }

    @Test
    void derVerwalterSiehtWasDasHeimnetzVerlaesst() throws Exception {
        stelleEin("http://10.0.0.5", null, false);
        frage(get("/api/ziele/ausserhalb"), verwalter)
                .andExpect(jsonPath("$.length()").value(0));

        stelleEin("https://192.0.2.1", null, true);
        frage(get("/api/ziele/ausserhalb"), verwalter)
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].zweck.schluessel").value("ziel.llm"))
                .andExpect(jsonPath("$[0].adresse").value("192.0.2.1:443"))
                .andExpect(jsonPath("$[0].inhalt").value(Deutsch.lautet(containsString("Textstellen"))));
        frage(get("/api/ziele/ausserhalb"), angemeldet()).andExpect(status().isForbidden());
    }

    @Test
    void eineWeiterleitungAufEinAnderesZielWirdNichtBefolgt() throws Exception {
        try (LlmAttrappe anderer = new LlmAttrappe()) {
            server.weiterleitung = anderer.adresse();
            stelleEin(server.adresse().toString(), GEHEIM, false);
            warteAuf(Zustand.NICHT_BEREIT);

            assertThat(llm.hinweis())
                    .hasValueSatisfying(
                            text -> assertThat(Deutsch.von(text)).contains("leitet auf einen anderen weiter"));
            assertThat(anderer.anmeldungen).isEmpty();
        }
    }

    @Test
    void einSchluesselGehtNieAnEinenAnderenServer() throws Exception {
        stelleEin(server.adresse().toString(), GEHEIM, false);
        stelleEin(server.adresse().toString(), null, false);
        frage(get("/api/llm"), verwalter)
                .andExpect(jsonPath("$.angaben.schluesselHinterlegt").value(true));

        try (LlmAttrappe anderer = new LlmAttrappe()) {
            stelleEin(anderer.adresse().toString(), null, false);
            warteAuf(Zustand.BEREIT);
            assertThat(anderer.anmeldungen).containsOnly("null");
        }
        assertThat(anzahlZugaenge()).isZero();
    }

    @Test
    void entfernenLoeschtAuchDenSchluessel() throws Exception {
        stelleEin(server.adresse().toString(), GEHEIM, false);
        assertThat(anzahlZugaenge()).isEqualTo(1);

        frage(delete("/api/llm").with(csrf()), verwalter).andExpect(status().isNoContent());

        warteAuf(Zustand.NICHT_EINGESTELLT);
        assertThat(anzahlZugaenge()).isZero();
        frage(delete("/api/llm").with(csrf()), verwalter).andExpect(status().isNotFound());
    }

    @Test
    void nurDerVerwalterSiehtUndAendertDasLlm() throws Exception {
        frage(get("/api/llm"), angemeldet()).andExpect(status().isForbidden());
        frage(delete("/api/llm").with(csrf()), angemeldet()).andExpect(status().isForbidden());
        frage(post("/api/llm/test").with(csrf()), angemeldet()).andExpect(status().isForbidden());
        frage(
                        put("/api/llm")
                                .with(csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"adresse\": \"http://10.0.0.5\", \"modell\": \"x\", \"ausserhalbBestaetigt\": true}"),
                        angemeldet())
                .andExpect(status().isForbidden());
    }

    private ResultActions stelleEin(String adresse, String schluessel, boolean bestaetigt) throws Exception {
        Map<String, Object> angaben = new HashMap<>();
        angaben.put("adresse", adresse);
        angaben.put("modell", "probe");
        angaben.put("schluessel", schluessel);
        angaben.put("ausserhalbBestaetigt", bestaetigt);
        return frage(
                put("/api/llm")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(angaben)),
                verwalter);
    }

    private ResultActions frage(MockHttpServletRequestBuilder anfrage, RequestPostProcessor person) throws Exception {
        return mockMvc.perform(anfrage.with(person));
    }

    private long anzahlZugaenge() {
        return Zugriff.alsDienst(
                () -> jdbc.sql("select count(*) from zugang").query(Long.class).single());
    }

    private void warteAuf(Zustand zustand) {
        Instant ende = Instant.now().plus(Duration.ofSeconds(20));
        while (llm.stand().zustand() != zustand) {
            assertThat(Instant.now())
                    .as("Zustand %s statt %s", llm.stand(), zustand)
                    .isBefore(ende);
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
