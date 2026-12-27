package io.github.damaurer.wuehlmaus.websuche;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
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
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.personen.Person;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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

/** Einstellen, prüfen, suchen. Der Suchdienst ist eine Attrappe. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class WebsucheTest {

    private static final String GEHEIM = "brave-ganz-geheim";
    private static final Suchattrappe SUCHDIENST = starte();

    @TempDir
    private static Path ordner;

    @DynamicPropertySource
    static void angaben(DynamicPropertyRegistry angaben) throws IOException {
        Path datei = Files.writeString(ordner.resolve("hauptschluessel"), "1:" + "A".repeat(43) + "=");
        angaben.add("wuehlmaus.hauptschluessel", datei::toString);
        angaben.add("wuehlmaus.websuche.brave", () -> SUCHDIENST.adresse() + "/res/v1/web/search");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcClient jdbc;

    private final JsonMapper json = new JsonMapper();
    private Testdokumente daten;
    private UUID erika;
    private RequestPostProcessor verwalter;

    private static Suchattrappe starte() {
        try {
            return new Suchattrappe();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @BeforeEach
    void leere() {
        Zugriff.alsDienst(() -> {
            jdbc.sql("delete from einstellung").update();
            jdbc.sql("delete from zugang").update();
            return jdbc.sql("delete from websuche_ergebnis").update();
        });
        daten = new Testdokumente(jdbc);
        erika = daten.person("Erika Muster");
        verwalter = angemeldet(daten.person("Vera"), Person.Rolle.VERWALTER);
        SUCHDIENST.anfragen.clear();
        SUCHDIENST.schluessel.clear();
        SUCHDIENST.status = 200;
        SUCHDIENST.antwort = "{\"results\": []}";
    }

    @AfterEach
    void raeumeAuf() {
        Zugriff.alsDienst(() -> jdbc.sql("delete from einstellung").update());
    }

    @Test
    void ohneEinrichtungIstSieAus() throws Exception {
        frage(get("/api/zustand"), angemeldet(erika, Person.Rolle.NUTZER))
                .andExpect(jsonPath("$.websuche").value(false));
        frage(get("/api/websuche"), verwalter)
                .andExpect(jsonPath("$.anbieter").doesNotExist())
                .andExpect(jsonPath("$.verlaesslichkeit.suchen").value(0));
        suche(karte(), "Elterngeld").andExpect(status().isConflict());
        assertThat(SUCHDIENST.anfragen).isEmpty();
    }

    @Test
    void nurDerVerwalterStelltSieEinUndDabeiGehtNichtsHinaus() throws Exception {
        for (MockHttpServletRequestBuilder aufruf : List.of(
                get("/api/websuche"), put("/api/websuche"), delete("/api/websuche"), post("/api/websuche/probe"))) {
            frage(
                            aufruf.contentType(MediaType.APPLICATION_JSON)
                                    .content(json.writeValueAsString(Map.of(
                                            "anbieter",
                                            "SEARXNG",
                                            "adresse",
                                            SUCHDIENST.adresse(),
                                            "bestaetigt",
                                            false))),
                            angemeldet(erika, Person.Rolle.NUTZER))
                    .andExpect(status().isForbidden());
        }

        stelleEin("SEARXNG", SUCHDIENST.adresse() + "/search", null, false).andExpect(status().isNoContent());

        frage(get("/api/websuche"), verwalter)
                .andExpect(jsonPath("$.anbieter").value("SEARXNG"))
                .andExpect(jsonPath("$.adresse").value(SUCHDIENST.adresse()));
        frage(get("/api/zustand"), angemeldet(erika, Person.Rolle.NUTZER))
                .andExpect(jsonPath("$.websuche").value(true));
        frage(delete("/api/websuche"), verwalter).andExpect(status().isNoContent());
        frage(get("/api/zustand"), angemeldet(erika, Person.Rolle.NUTZER))
                .andExpect(jsonPath("$.websuche").value(false));
        assertThat(SUCHDIENST.anfragen).isEmpty();
    }

    @Test
    void ausserhalbDesHeimnetzesBrauchtEsEineBestaetigung() throws Exception {
        stelleEin("SEARXNG", "https://192.0.2.1", null, false).andExpect(status().isConflict());
        stelleEin("BRAVE", null, GEHEIM, false)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.text").value(Deutsch.lautet(containsString("Brave"))));
        stelleEin("BRAVE", null, null, true).andExpect(status().isBadRequest());
        stelleEin("SEARXNG", "ftp://suche", null, true).andExpect(status().isBadRequest());
        frage(get("/api/websuche"), verwalter).andExpect(jsonPath("$.anbieter").doesNotExist());

        stelleEin("SEARXNG", "https://192.0.2.1", null, true).andExpect(status().isNoContent());
    }

    @Test
    void searxngBekommtNurDenSuchtextUndSeineTrefferSindReinerText() throws Exception {
        stelleEin("SEARXNG", SUCHDIENST.adresse(), null, false);
        SUCHDIENST.antwort = """
                {"results": [
                  {"title": "<b>Eltern</b>geld &amp; mehr", "url": "https://amt.example/a?b=1", "content": "So  viel\\ngibt es",
                   "thumbnail": "https://zaehlt.example/pixel.png"},
                  {"title": "Böse", "url": "javascript:alert(1)", "content": ""},
                  {"title": "Anmeldung", "url": "https://name:wort@amt.example/", "content": ""},
                  {"title": "", "url": "http://ohne-titel.example/", "content": null}],
                 "unresponsive_engines": [["eine", "timeout"]]}
                """;
        UUID karte = karte();

        suche(karte, " Elterngeld  Höhe\n2026 ")
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        [{"titel": "Elterngeld & mehr", "adresse": "https://amt.example/a?b=1", "auszug": "So viel gibt es"},
                         {"titel": "http://ohne-titel.example/", "adresse": "http://ohne-titel.example/", "auszug": ""}]
                        """))
                .andExpect(content().string(not(containsString("pixel"))));

        assertThat(SUCHDIENST.anfragen).singleElement().satisfies(anfrage -> {
            assertThat(anfrage.getPath()).isEqualTo("/search");
            assertThat(anfrage.getQuery()).isEqualTo("q=Elterngeld Höhe 2026&format=json&language=de");
        });
        assertThat(Zugriff.alsPerson(
                        erika,
                        () -> jdbc.sql("select suchtext from websuche where id = ? and gesucht_am is not null")
                                .param(karte)
                                .query(String.class)
                                .single()))
                .isEqualTo("Elterngeld Höhe 2026");
    }

    @Test
    void braveBekommtDenSchluesselUndNiemandSonstSiehtIhn() throws Exception {
        stelleEin("BRAVE", null, GEHEIM, true).andExpect(status().isNoContent());
        SUCHDIENST.antwort = """
                {"web": {"results": [{"title": "Treffer", "url": "https://amt.example/", "description": "Auszug"}]}}
                """;

        suche(karte(), "Elterngeld")
                .andExpect(jsonPath("$[0].titel").value("Treffer"))
                .andExpect(jsonPath("$[0].auszug").value("Auszug"));

        assertThat(SUCHDIENST.schluessel).containsExactly(GEHEIM);
        frage(get("/api/websuche"), verwalter)
                .andExpect(jsonPath("$.schluesselHinterlegt").value(true))
                .andExpect(content().string(not(containsString(GEHEIM))));
        assertThat(Zugriff.alsDienst(() -> jdbc.sql(
                                "select string_agg(e::text, '') || (select string_agg(p::text, '') from protokoll p)"
                                        + " from einstellung e")
                        .query(String.class)
                        .single()))
                .contains("websuche_eingestellt")
                .doesNotContain(GEHEIM);

        // Ohne neue Angabe gilt er weiter, mit der eigenen Suche verschwindet er.
        stelleEin("BRAVE", null, null, true).andExpect(status().isNoContent());
        stelleEin("SEARXNG", SUCHDIENST.adresse(), null, false).andExpect(status().isNoContent());
        assertThat(Zugriff.alsDienst(() -> jdbc.sql("select count(*) from zugang")
                        .query(Integer.class)
                        .single()))
                .isZero();
    }

    @Test
    void persoenlichesGehtNurMitEigenerZustimmungHinaus() throws Exception {
        stelleEin("SEARXNG", SUCHDIENST.adresse(), null, false);
        UUID karte = karte();
        String text = "Erika Muster Kundennummer 5512345";

        frage(
                        post("/api/websuche/pruefung")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(json.writeValueAsString(Map.of("text", text))),
                        angemeldet(erika, Person.Rolle.NUTZER))
                .andExpect(content().json("[{\"anfang\": 0, \"ende\": 12}, {\"anfang\": 26, \"ende\": 33}]"));
        suche(karte, text).andExpect(status().isConflict());
        suche(karte, text, "Erika Muster").andExpect(status().isConflict());
        suche(karte, text, "Erika Muster", "5512346").andExpect(status().isConflict());
        assertThat(SUCHDIENST.anfragen).isEmpty();

        suche(karte, text, "Erika Muster", "5512345").andExpect(status().isOk());
        assertThat(SUCHDIENST.anfragen).hasSize(1);
    }

    @Test
    void mitEinerFremdenKarteUndMitUnpassendemTextGehtNichtsHinaus() throws Exception {
        stelleEin("SEARXNG", SUCHDIENST.adresse(), null, false);
        UUID karte = karte();

        frage(
                        post("/api/websuche/karten/{id}/suche", karte)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"text\": \"Elterngeld\"}"),
                        verwalter)
                .andExpect(status().isNotFound());
        suche(karte, "  ").andExpect(status().isBadRequest());
        suche(karte, "wort ".repeat(50)).andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/websuche/karten/{id}/suche", karte)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\": \"Elterngeld\"}")
                        .with(csrf()))
                .andExpect(status().isUnauthorized());
        assertThat(SUCHDIENST.anfragen).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    SEARXNG | 403 | {}                                                             | JSON
                    SEARXNG | 302 | {}                                                             | 302
                    SEARXNG | 200 | <html>                                                         | SearXNG
                    SEARXNG | 200 | {"results": [], "unresponsive_engines": [["eine", "CAPTCHA"]]} | Suchmaschinen
                    BRAVE   | 422 | {}                                                             | Schlüssel
                    BRAVE   | 429 | {}                                                             | Kontingent
                    """)
    void eineStoerungIstKeinLeeresErgebnis(String anbieter, int code, String antwort, String erwartet)
            throws Exception {
        stelleEin(anbieter, SUCHDIENST.adresse(), GEHEIM, true);
        SUCHDIENST.status = code;
        SUCHDIENST.antwort = antwort;

        suche(karte(), "Elterngeld")
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.text").value(Deutsch.lautet(containsString(erwartet))));

        // Einer Umleitung folgt sie nicht.
        assertThat(SUCHDIENST.anfragen).hasSize(1);
    }

    @Test
    void derVerwalterSiehtWieVerlaesslichSieIstAberNichtWasGesuchtWurde() throws Exception {
        stelleEin("SEARXNG", SUCHDIENST.adresse(), null, false);
        suche(karte(), "Schuldnerberatung");
        SUCHDIENST.antwort = "{\"results\": [{\"title\": \"a\", \"url\": \"https://a.example\"}]}";
        frage(post("/api/websuche/probe"), verwalter)
                .andExpect(jsonPath("$.treffer").value(1));
        SUCHDIENST.status = 500;
        suche(karte(), "Schuldnerberatung");
        Zugriff.alsDienst(() -> jdbc.sql("insert into websuche_ergebnis (anbieter, ergebnis, am)"
                        + " values ('searxng', 'treffer', now() - interval '31 days')")
                .update());

        frage(get("/api/websuche"), verwalter)
                .andExpect(content().json("""
                        {"verlaesslichkeit": {"suchen": 3, "mitTreffern": 1, "ohneTreffer": 1, "gescheitert": 1}}
                        """))
                .andExpect(content().string(not(containsString("Schuldner"))));
    }

    @ParameterizedTest
    @CsvSource({
        "192.168.178.20:8080, http://192.168.178.20:8080",
        "http://Suche:8080/search, http://suche:8080",
        "https://suche.example/searxng/, https://suche.example/searxng"
    })
    void adressenDuerfenKurzOderZuLangSein(String eingabe, String adresse) {
        assertThat(Websucheinstellungen.bereinige(eingabe)).hasToString(adresse);
        Assertions.assertThatExceptionOfType(Abgelehnt.class)
                .isThrownBy(() -> Websucheinstellungen.bereinige(adresse + "/?q=x"));
    }

    /** Eine Karte in einem eigenen Gespräch von Erika. */
    private UUID karte() {
        return Zugriff.alsPerson(erika, () -> {
            UUID gespraech = neu("insert into gespraech (person_id, titel) values (?, 'Probe') returning id", erika);
            UUID nachricht = neu("""
                    insert into nachricht (gespraech_id, rolle, text, zustand)
                    values (?, 'wuehlmaus', '{}', 'fertig') returning id
                    """, gespraech);
            return neu(
                    "insert into websuche (person_id, nachricht_id, suchtext) values (?, ?, 'x') returning id",
                    erika,
                    nachricht);
        });
    }

    private UUID neu(String befehl, Object... werte) {
        return jdbc.sql(befehl).params(werte).query(UUID.class).single();
    }

    private ResultActions suche(UUID karte, String text, String... zugelassen) throws Exception {
        return frage(
                post("/api/websuche/karten/{id}/suche", karte)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("text", text, "zugelassen", Set.of(zugelassen)))),
                angemeldet(erika, Person.Rolle.NUTZER));
    }

    private ResultActions stelleEin(String anbieter, String adresse, String schluessel, boolean bestaetigt)
            throws Exception {
        var angaben = json.createObjectNode()
                .put("anbieter", anbieter)
                .put("adresse", adresse)
                .put("schluessel", schluessel)
                .put("bestaetigt", bestaetigt);
        return frage(
                put("/api/websuche").contentType(MediaType.APPLICATION_JSON).content(angaben.toString()), verwalter);
    }

    private ResultActions frage(MockHttpServletRequestBuilder aufruf, RequestPostProcessor wer) throws Exception {
        return mockMvc.perform(aufruf.with(wer).with(csrf()));
    }
}
