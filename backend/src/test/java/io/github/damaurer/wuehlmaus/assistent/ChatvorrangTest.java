package io.github.damaurer.wuehlmaus.assistent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Gespraech;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Zustand;
import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart;
import io.github.damaurer.wuehlmaus.auftraege.NeuerAuftrag;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.modelle.Llm;
import io.github.damaurer.wuehlmaus.modelle.LlmAttrappe;
import io.github.damaurer.wuehlmaus.personen.Person;
import io.github.damaurer.wuehlmaus.personen.Testanmeldung;
import java.time.Duration;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/** Eine Frage im Chat, während das LLM für einen Hintergrundauftrag rechnet. */
@SpringBootTest(properties = {"wuehlmaus.llm.nachsehen=200ms", "wuehlmaus.auftraege.nachfrage=20ms"})
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class ChatvorrangTest {

    @TestConfiguration(proxyBeanMethods = false)
    static class Hintergrund {

        @Bean
        Auftragsart fragtDasLlm(Llm llm) {
            return new Auftragsart() {

                @Override
                public String name() {
                    return "fragt_das_llm";
                }

                @Override
                public Text bezeichnung() {
                    return Text.von("auftrag.art.unbekannt");
                }

                @Override
                public boolean brauchtLlm() {
                    return true;
                }

                @Override
                public Abschluss fuehreAus(Auftrag auftrag) throws Exception {
                    llm.modell().call("Ordne das ein.");
                    return Abschluss.NICHTS;
                }
            };
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private Llm llm;

    @Autowired
    private Gespraeche gespraeche;

    @Autowired
    private Auftraege auftraege;

    @Autowired
    private JdbcClient jdbc;

    @Test
    void dieFrageUnterbrichtDasLlmUndDerAuftragWirdNachgeholt() throws Exception {
        UUID erika = new Testdokumente(jdbc).person("Erika");
        try (LlmAttrappe server = new LlmAttrappe()) {
            mockMvc.perform(put("/api/llm")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"adresse\": \"" + server.adresse()
                                    + "\", \"modell\": \"probe\", \"ausserhalbBestaetigt\": false}")
                            .with(Testanmeldung.angemeldet(erika, Person.Rolle.VERWALTER))
                            .with(csrf()))
                    .andExpect(status().isNoContent());
            warteBis(llm::bereit);
            server.bleibtHaengen.set(1);
            Zugriff.alsDienst(() -> auftraege.stelleEin(NeuerAuftrag.fuer("fragt_das_llm")));
            warteBis(() -> server.bleibtHaengen.get() == 0);

            server.freigabe.drainPermits();
            Gespraech gespraech = Zugriff.alsPerson(erika, () -> gespraeche.frage(erika, null, "Hallo"));

            // Sofort, obwohl das LLM noch kein Wort geschickt hat.
            warteBis(() -> auftrag("zustand").equals("bereit"));
            server.haengendeSchreiben.countDown();
            warteBis(() -> server.haengendeGetrennt.get() == 1);
            Thread.sleep(300);
            assertThat(auftrag("zustand")).isEqualTo("bereit");

            server.freigabe.release(1_000_000);
            warteBis(() -> auftrag("zustand").equals("fertig"));
            assertThat(auftrag("versuche::text")).isEqualTo("1");
            assertThat(auftrag("coalesce(letzter_fehler, '')")).isEmpty();
            assertThat(Zugriff.alsPerson(erika, () -> gespraeche.lies(erika, gespraech.id()))
                            .nachrichten()
                            .getLast()
                            .zustand())
                    .isEqualTo(Zustand.FERTIG);
        }
    }

    private String auftrag(String spalte) {
        return Zugriff.alsDienst(() -> jdbc.sql("select " + spalte + " from auftrag where art = 'fragt_das_llm'")
                .query(String.class)
                .single());
    }

    private static void warteBis(BooleanSupplier bedingung) throws InterruptedException {
        long bis = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (!bedingung.getAsBoolean()) {
            assertThat(System.nanoTime()).as("Es dauert zu lange").isLessThan(bis);
            Thread.sleep(20);
        }
    }
}
