package io.github.damaurer.wuehlmaus.api;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@SpringBootTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
@Import({Datenbankcontainer.class, FehlerbehandlungTest.Beispiel.class})
class FehlerbehandlungTest {

    private static final String GEHEIM = "Steuernummer 12/345";

    record Eingabe(int zahl) {}

    @RestController
    static class Beispiel {

        @GetMapping("/beispiel/gesperrt")
        void gesperrt() {
            throw new NichtGefunden();
        }

        @GetMapping("/beispiel/kaputt")
        void kaputt() {
            throw new IllegalStateException(GEHEIM, new IllegalArgumentException(GEHEIM));
        }

        @PostMapping("/beispiel")
        void nimm(@RequestBody Eingabe eingabe) {}
    }

    @Autowired
    private MockMvc mockMvc;

    @Test
    void gesperrtUndNichtVorhandenSehenGleichAus() throws Exception {
        String gesperrt = antwortOhneAdresse("/api/beispiel/gesperrt");

        assertThat(gesperrt).contains("fehler.nichtGefunden");
        assertThat(antwortOhneAdresse("/api/gibt/es/nicht")).isEqualTo(gesperrt);
    }

    @Test
    void unerwarteterFehlerVerraetNichts(CapturedOutput ausgabe) throws Exception {
        String antwort = mockMvc.perform(get("/api/beispiel/kaputt").with(angemeldet()))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.text.schluessel").value("fehler.unerwartet"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(antwort).doesNotContain(GEHEIM);
        assertThat(ausgabe)
                .contains("IllegalStateException", "IllegalArgumentException", "FehlerbehandlungTest.java")
                .doesNotContain(GEHEIM);
    }

    @Test
    void unlesbareAnfrageErscheintWederInDerAntwortNochImProtokoll(CapturedOutput ausgabe) throws Exception {
        String antwort = mockMvc.perform(post("/api/beispiel")
                        .with(angemeldet())
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"zahl\": \"" + GEHEIM + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.text.schluessel").value("fehler.ungueltigeAnfrage"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(antwort).doesNotContain(GEHEIM);
        assertThat(ausgabe).doesNotContain(GEHEIM);
    }

    @Test
    void falscheMethodeNenntDieErlaubte() throws Exception {
        mockMvc.perform(get("/api/beispiel").with(angemeldet()))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().string("Allow", "POST"))
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON));
    }

    private String antwortOhneAdresse(String adresse) throws Exception {
        return mockMvc.perform(get(adresse).with(angemeldet()))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andReturn()
                .getResponse()
                .getContentAsString()
                .replace(adresse, "");
    }
}
