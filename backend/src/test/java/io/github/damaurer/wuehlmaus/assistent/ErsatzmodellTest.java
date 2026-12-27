package io.github.damaurer.wuehlmaus.assistent;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Beleglage;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Karte;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Nachricht;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Zustand;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.modelle.Ersatzmodell;
import io.github.damaurer.wuehlmaus.modelle.Llm;
import io.github.damaurer.wuehlmaus.modelle.LlmAttrappe;
import io.github.damaurer.wuehlmaus.personen.Person;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = {"wuehlmaus.llm.nachsehen=200ms", "wuehlmaus.ersatzmodell.nachsehen=200ms"})
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class ErsatzmodellTest {

    private static final String GEFUNDEN = """
            {"art": "frage", "zitate": [{"dokument": 1, "zeile": "Nistkastenrechnung 77,70 EUR"}],
             "rechnung": "keine", "werte": [], "antwort": "Sie kostet 77,70 EUR."}
            """;
    private static final String AUFTRAG =
            "{\"art\": \"auftrag\", \"zitate\": [], \"rechnung\": \"keine\", \"werte\": [], \"antwort\": \"Erledigt.\"}";

    private static LlmAttrappe ersatz;

    @DynamicPropertySource
    static void adresse(DynamicPropertyRegistry angaben) {
        angaben.add("wuehlmaus.ersatzmodell.adresse", () -> ersatz.adresse().toString());
    }

    @BeforeAll
    static void starteErsatz() throws IOException {
        ersatz = new LlmAttrappe();
        ersatz.modell = "ersatzmodell";
    }

    @AfterAll
    static void beendeErsatz() {
        ersatz.close();
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private Llm llm;

    @Autowired
    private Ersatzmodell ersatzmodell;

    @Autowired
    private Gespraeche gespraeche;

    @Autowired
    private JdbcClient jdbc;

    private UUID erika;
    private LlmAttrappe server;

    @BeforeEach
    void starte() throws Exception {
        Testdokumente daten = new Testdokumente(jdbc);
        erika = daten.person("Erika");
        UUID dokument = daten.dokument(daten.ordner(null), null);
        Zugriff.alsDienst(() -> {
            jdbc.sql("insert into dokument_besitzer values (?, ?)")
                    .params(dokument, erika)
                    .update();
            jdbc.sql("insert into seite (dokument_id, nr, text, gewinnung) values (?, 1, ?, 'struktur')")
                    .params(dokument, "Nistkastenrechnung 77,70 EUR")
                    .update();
            jdbc.sql("insert into abschnitt (dokument_id, seite, nr, text) values (?, 1, 1, ?)")
                    .params(dokument, "Nistkastenrechnung 77,70 EUR")
                    .update();
            return null;
        });
        ersatz.teile = List.of(GEFUNDEN);
        warteBis(ersatzmodell::bereit);
        server = new LlmAttrappe();
        server.teile = List.of("Vom LLM.");
        mockMvc.perform(put("/api/llm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"adresse\": \"" + server.adresse()
                                + "\", \"modell\": \"probe\", \"ausserhalbBestaetigt\": false}")
                        .with(angemeldet(erika, Person.Rolle.VERWALTER))
                        .with(csrf()))
                .andExpect(status().isNoContent());
        warteBis(llm::bereit);
    }

    @AfterEach
    void beende() {
        server.haengendeSchreiben.countDown();
        server.freigabe.release(1_000_000);
        server.close();
    }

    @Test
    void faelltDasLlmAusAntwortetDasErsatzmodellUndNachDerRueckkehrWiederDasLlm() throws Exception {
        Nachricht vorher = frage("Nistkastenrechnung");
        assertThat(vorher.text()).startsWith("Vom LLM.");
        assertThat(vorher.ersatzmodell()).isFalse();
        zustand(null);

        // Gleich danach weiß die App noch nichts vom Ausfall, sie merkt ihn erst an dieser Frage.
        int port = server.port();
        server.close();
        Nachricht ersetzt = frage("Nistkastenrechnung");
        assertThat(ersetzt.text()).isEqualTo("Sie kostet 77,70 EUR.\n„Nistkastenrechnung 77,70 EUR“ [1]");
        assertThat(ersetzt.ersatzmodell()).isTrue();
        assertThat(ersetzt.zustand()).isEqualTo(Zustand.FERTIG);
        assertThat(ersetzt.beleglage()).isEqualTo(Beleglage.BELEGT);
        assertThat(ersetzt.unbelegt()).isEmpty();
        assertThat(ersetzt.karten()).extracting(Karte::quelle).containsExactly(true);
        assertThat(ersatz.letzteAnfrage.path("response_format").toString()).contains("zitate");
        warteBis(() -> !llm.bereit());
        zustand("ersatzmodell.aktiv");

        server = new LlmAttrappe(port);
        server.teile = List.of("Wieder da.");
        warteBis(llm::bereit);
        Nachricht danach = frage("Nistkastenrechnung");
        assertThat(danach.text()).startsWith("Wieder da.");
        assertThat(danach.ersatzmodell()).isFalse();
        zustand(null);
    }

    @Test
    void ohneEingestelltesLlmAntwortetEsImmer() throws Exception {
        mockMvc.perform(delete("/api/llm")
                        .with(angemeldet(erika, Person.Rolle.VERWALTER))
                        .with(csrf()))
                .andExpect(status().isNoContent());
        warteBis(() -> !llm.bereit());
        assertThat(frage("Nistkastenrechnung").ersatzmodell()).isTrue();
        zustand("ersatzmodell.aktivOhneLlm");
    }

    @Test
    void einLlmDasMittenInDerFrageVerstummtWirdAbgeloest() throws Exception {
        server.freigabe.drainPermits();
        UUID gespraech = stelle("Nistkastenrechnung");
        warteBis(() -> server.letzteAnfrage != null);
        // Der Server hält die Verbindung offen, antwortet auf neue Anfragen aber nicht mehr richtig.
        server.schluessel = "neu";
        assertThat(fertig(gespraech).ersatzmodell()).isTrue();
    }

    @Test
    void mittenInEinerAntwortWechseltDasModellNicht() throws Exception {
        server.reisstAb = true;
        Nachricht antwort = frage("Nistkastenrechnung");
        assertThat(antwort.text()).startsWith("Vom LLM.");
        assertThat(antwort.zustand()).isEqualTo(Zustand.GESCHEITERT);
        assertThat(antwort.ersatzmodell()).isFalse();
    }

    @Test
    void beiEinemUnklarenAuftragFragtDieAppNach() throws Exception {
        server.close();
        ersatz.teile = List.of(AUFTRAG);
        Nachricht antwort = frage("Die Nistkastenrechnung kann weg");
        assertThat(antwort.eigenerText().schluessel()).isEqualTo("chat.auftragUnklar");
        assertThat(antwort.ersatzmodell()).isTrue();
        assertThat(antwort.text()).isEmpty();
        assertThat(antwort.karten()).isEmpty();
        assertThat(antwort.gesucht()).isNull();
        assertThat(antwort.aktion()).isNull();
    }

    @Test
    void antwortetAuchDasErsatzmodellNichtBrauchbarStehtDaWarum() throws Exception {
        // Der Server ist noch da. Fehlte er, hinge der Grund davon ab, ob die App den Ausfall schon bemerkt hat.
        server.fehlerBeimAntworten = 500;
        ersatz.teile = List.of("Kein JSON");
        Nachricht antwort = frage("Nistkastenrechnung");
        assertThat(antwort.zustand()).isEqualTo(Zustand.GESCHEITERT);
        assertThat(antwort.hinweis().schluessel()).isEqualTo("chat.hinweis.keineAntwort");
        assertThat(antwort.karten()).hasSize(1);
    }

    private void zustand(String erwartet) throws Exception {
        var antwort = mockMvc.perform(get("/api/zustand").with(angemeldet(erika, Person.Rolle.NUTZER)));
        if (erwartet == null) {
            antwort.andExpect(jsonPath("$.ersatzmodell").doesNotExist());
        } else {
            antwort.andExpect(jsonPath("$.ersatzmodell.schluessel").value(erwartet));
        }
    }

    private Nachricht frage(String text) throws InterruptedException {
        return fertig(stelle(text));
    }

    private UUID stelle(String text) {
        return Zugriff.alsPerson(erika, () -> gespraeche.frage(erika, null, text))
                .id();
    }

    private Nachricht fertig(UUID gespraech) throws InterruptedException {
        warteBis(() -> letzte(gespraech).zustand() != Zustand.LAEUFT);
        return letzte(gespraech);
    }

    private Nachricht letzte(UUID gespraech) {
        return Zugriff.alsPerson(erika, () -> gespraeche.lies(erika, gespraech))
                .nachrichten()
                .getLast();
    }

    private static void warteBis(BooleanSupplier bedingung) throws InterruptedException {
        long bis = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (!bedingung.getAsBoolean()) {
            assertThat(System.nanoTime()).as("Es dauert zu lange").isLessThan(bis);
            Thread.sleep(20);
        }
    }
}
