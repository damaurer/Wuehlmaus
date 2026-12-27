package io.github.damaurer.wuehlmaus;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.damaurer.wuehlmaus.api.Deutsch;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class WuehlmausAnwendungTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void startetUndMeldetSichGesund() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void meldetDerOberflaecheDenZustand() throws Exception {
        mockMvc.perform(get("/api/zustand"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bereit").value(true))
                .andExpect(jsonPath("$.hinweise").isEmpty());
    }

    @Test
    void startetOhneHauptschluesselUndSagtWasFehlt() throws Exception {
        mockMvc.perform(get("/api/zustand").with(angemeldet()))
                .andExpect(jsonPath("$.bereit").value(true))
                .andExpect(jsonPath("$.hinweise[0]").value(Deutsch.lautet(startsWith("Der Hauptschlüssel fehlt."))));
    }

    @Test
    void gibtNurDenZustandNachAussen() throws Exception {
        mockMvc.perform(get("/actuator/env").with(angemeldet())).andExpect(status().isNotFound());
    }
}
