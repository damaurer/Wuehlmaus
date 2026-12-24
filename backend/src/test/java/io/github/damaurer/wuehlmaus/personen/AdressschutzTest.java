package io.github.damaurer.wuehlmaus.personen;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** Geht alle Adressen der Anwendung durch, auch solche, die später dazukommen. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class AdressschutzTest {

    /** Kommt hier etwas dazu, ist es für jeden im WLAN offen. */
    private static final Set<String> OHNE_SITZUNG = Set.of(
            "GET /api/zustand",
            "GET /api/anmeldung",
            "POST /api/anmeldung",
            "DELETE /api/anmeldung",
            "POST /api/anmeldung/ersteinrichtung");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping adressen;

    @Test
    void ohneSitzungGehenNurAnmeldungUndZustand() throws Exception {
        Set<String> offen = new TreeSet<>();
        for (String adresse : alleAdressen()) {
            String[] teile = adresse.split(" ");
            int status = mockMvc.perform(request(HttpMethod.valueOf(teile[0]), mitWerten(teile[1]))
                            .with(csrf()))
                    .andReturn()
                    .getResponse()
                    .getStatus();
            if (status != 401) {
                offen.add(adresse);
            }
        }
        assertThat(offen).containsExactlyInAnyOrderElementsOf(OHNE_SITZUNG);
    }

    @Test
    void ohneKennungGegenFremdeSeitenAendertNiemandEtwas() throws Exception {
        for (String adresse : alleAdressen()) {
            String[] teile = adresse.split(" ");
            if (!teile[0].equals("GET")) {
                mockMvc.perform(request(HttpMethod.valueOf(teile[0]), mitWerten(teile[1]))
                                .with(angemeldet(Person.Rolle.VERWALTER)))
                        .andExpect(status().isForbidden());
            }
        }
    }

    @Test
    void auchUnbekannteAdressenVerlangenEineSitzung() throws Exception {
        for (String adresse : new String[] {"/api/gibt-es-nicht", "/actuator", "/"}) {
            mockMvc.perform(get(adresse))
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.text.schluessel").value("fehler.nichtAngemeldet"));
        }
    }

    private Set<String> alleAdressen() {
        Set<String> ergebnis = new TreeSet<>();
        adressen.getHandlerMethods().keySet().forEach(zuordnung -> {
            for (String pfad : zuordnung.getPatternValues()) {
                if (pfad.startsWith("/api")) {
                    assertThat(zuordnung.getMethodsCondition().getMethods())
                            .as("Methode zu %s", pfad)
                            .isNotEmpty();
                    for (RequestMethod methode : zuordnung.getMethodsCondition().getMethods()) {
                        ergebnis.add(methode + " " + pfad);
                    }
                }
            }
        });
        assertThat(ergebnis).contains("GET /api/personen").containsAll(OHNE_SITZUNG);
        return ergebnis;
    }

    private static String mitWerten(String pfad) {
        return pfad.replaceAll("\\{[^}]+}", UUID.randomUUID().toString());
    }
}
