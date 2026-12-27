package io.github.damaurer.wuehlmaus.assistent;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.assistent.Antwortlauf.Weckstand;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Nachricht;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Zustand;
import io.github.damaurer.wuehlmaus.auftraege.Chatvorrang;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.modelle.Ersatzbetrieb;
import io.github.damaurer.wuehlmaus.modelle.Ersatzmodell;
import io.github.damaurer.wuehlmaus.modelle.Llm;
import io.github.damaurer.wuehlmaus.modelle.LlmAttrappe;
import io.github.damaurer.wuehlmaus.modelle.Weckattrappe;
import io.github.damaurer.wuehlmaus.modelle.Weckdienst;
import io.github.damaurer.wuehlmaus.personen.Person;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Der PC mit dem LLM schläft und wird geweckt, über den echten Wecker und sein Signal. Die Uhr stellt der Test. */
@SpringBootTest(
        properties = {
            "wuehlmaus.llm.nachsehen=100ms",
            "wuehlmaus.ersatzmodell.nachsehen=100ms",
            "wuehlmaus.auftraege.nachfrage=50ms",
            "wuehlmaus.wecken.nachsehen=50ms",
            "wuehlmaus.wecken.abfragen=50ms"
        })
@AutoConfigureMockMvc
@Import({Datenbankcontainer.class, WeckenTest.Uhr.class})
class WeckenTest {

    private static final ZoneId ZONE = ZoneId.of("Europe/Berlin");

    /** Geht richtig, bis der Test sie stellt. */
    static final class Stelluhr extends Clock {

        volatile Duration vor = Duration.ZERO;

        /** @param tage nach heute */
        void stelle(int tage, String uhrzeit) {
            Instant ziel = LocalDate.now(ZONE)
                    .plusDays(tage)
                    .atTime(LocalTime.parse(uhrzeit))
                    .atZone(ZONE)
                    .toInstant();
            vor = Duration.between(Instant.now(), ziel);
        }

        @Override
        public ZoneId getZone() {
            return ZONE;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Instant instant() {
            return Instant.now().plus(vor);
        }
    }

    @TestConfiguration
    static class Uhr {

        @Bean
        @Primary
        Stelluhr stelluhr() {
            return new Stelluhr();
        }
    }

    @TempDir
    private static Path ordner;

    private static LlmAttrappe ersatz;
    private static Weckattrappe wecker;

    @DynamicPropertySource
    static void angaben(DynamicPropertyRegistry angaben) {
        angaben.add("wuehlmaus.ersatzmodell.adresse", () -> ersatz.adresse().toString());
        angaben.add("wuehlmaus.wecken.wecker", () -> ordner.resolve("wecker").toString());
    }

    @BeforeAll
    static void starteGeraete() throws IOException {
        ersatz = new LlmAttrappe();
        ersatz.modell = "ersatzmodell";
        ersatz.teile = List.of("""
                {"art": "frage", "zitate": [{"dokument": 1, "zeile": "Nistkastenrechnung 77,70 EUR"}],
                 "rechnung": "keine", "werte": [], "antwort": "Sie kostet 77,70 EUR."}
                """);
        wecker = new Weckattrappe(ordner.resolve("wecker"));
    }

    @AfterAll
    static void beendeGeraete() throws IOException {
        ersatz.close();
        wecker.close();
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private Llm llm;

    @Autowired
    private Weckdienst weckdienst;

    @Autowired
    private Ersatzmodell ersatzmodell;

    @Autowired
    private Ersatzbetrieb ersatzbetrieb;

    @Autowired
    private Gespraeche gespraeche;

    @Autowired
    private Antworten antworten;

    @Autowired
    private Chatvorrang vorrang;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper json;

    @Autowired
    private Stelluhr uhr;

    private UUID erika;
    private LlmAttrappe pc;

    @BeforeEach
    void starte() throws Exception {
        uhr.stelle(0, "12:00");
        wecker.aufwachen = () -> {};
        wecker.signale.set(0);
        Testdokumente daten = new Testdokumente(jdbc);
        erika = daten.person("Erika");
        UUID dokument = daten.dokument(daten.ordner(null), null);
        Zugriff.alsDienst(() -> {
            jdbc.sql("delete from auftrag where braucht_llm").update();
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
        warteBis(ersatzmodell::bereit);
        pc = new LlmAttrappe();
        pc.teile = List.of("Vom LLM.");
        aendere(put("/api/llm"), """
                {"adresse": "%s", "modell": "probe", "ausserhalbBestaetigt": false}""".formatted(pc.adresse()), 204);
        warteBis(llm::bereit);
    }

    @AfterEach
    void beende() throws Exception {
        aendere(delete("/api/llm"), "", 204);
        pc.close();
    }

    @Test
    void eineFrageWecktDenPcUndErAntwortet() throws Exception {
        stelleEin("null", "null");
        schlaeftEin();
        assertThat(llmPc().path("faehrtHoch").asBoolean()).isFalse();
        assertThat(zustand().has("ersatzmodell")).isFalse();
        assertThat(zustand().path("hinweise").toString()).doesNotContain("llm.");

        UUID gespraech = stelle("Nistkastenrechnung");
        // Die Treffer stehen schon da, und wer lieber nicht wartet, erfährt, dass es kürzer ginge.
        warteBis(() -> weckstand(gespraech).beginn() != null);
        assertThat(lauf(gespraech).karten()).hasSize(1);
        assertThat(weckstand(gespraech).kurzMoeglich()).isTrue();
        assertThat(Duration.between(
                        weckstand(gespraech).beginn(), weckstand(gespraech).bis()))
                .isEqualTo(Duration.ofMinutes(3));
        assertThat(llmPc().path("faehrtHoch").asBoolean()).isTrue();
        assertThat(vorrang.gilt()).as("Andere Arbeit geht so lange weiter").isFalse();
        warteBis(() -> wecker.signale.get() > 0);

        pc.schlaeft = false;
        Nachricht antwort = fertig(gespraech);
        assertThat(antwort.text()).startsWith("Vom LLM.");
        assertThat(antwort.ersatzmodell()).isFalse();
        assertThat(vorrang.gilt()).isFalse();
        warteBis(() -> weckdienst.schlaeft().isEmpty());
        JsonNode letzter = uebersicht().path("letzter");
        assertThat(letzter.path("anlass").asString()).isEqualTo("FRAGE");
        assertThat(letzter.path("ergebnis").asString()).isEqualTo("BEREIT");
        assertThat(letzter.path("schonWach").asBoolean()).isFalse();
        assertThat(letzter.has("wachAm")).isTrue();
    }

    @Test
    void werNichtWartenWillBekommtDieKurzeAntwort() throws Exception {
        stelleEin("null", "null");
        schlaeftEin();
        UUID gespraech = stelle("Nistkastenrechnung");
        warteBis(() -> weckstand(gespraech).beginn() != null);
        aendere(
                post("/api/gespraeche/" + gespraech + "/antworten/"
                        + letzte(gespraech).id() + "/kurz"),
                "",
                204);
        Nachricht antwort = fertig(gespraech);
        assertThat(antwort.ersatzmodell()).isTrue();
        assertThat(antwort.text()).startsWith("Sie kostet 77,70 EUR.");
        // Der PC fährt trotzdem hoch, für die nächste Frage.
        assertThat(llmPc().path("faehrtHoch").asBoolean()).isTrue();
        pc.schlaeft = false;
        warteBis(llm::bereit);
        assertThat(fertig(stelle("Nistkastenrechnung")).text()).startsWith("Vom LLM.");
    }

    @Test
    void werAbbrichtWartetNichtLaenger() throws Exception {
        stelleEin("null", "null");
        schlaeftEin();
        UUID gespraech = stelle("Nistkastenrechnung");
        warteBis(() -> weckstand(gespraech).beginn() != null);
        aendere(
                post("/api/gespraeche/" + gespraech + "/antworten/"
                        + letzte(gespraech).id() + "/abbruch"),
                "",
                204);
        assertThat(fertig(gespraech).zustand()).isEqualTo(Zustand.ABGEBROCHEN);
        assertThat(vorrang.gilt()).isFalse();
    }

    @Test
    void wachtErNichtAufAntwortetDasErsatzmodellUndErstNachDerPauseKommtEinNeuerVersuch() throws Exception {
        stelleEin("null", "null");
        schlaeftEin();
        UUID gespraech = stelle("Nistkastenrechnung");
        warteBis(() -> weckstand(gespraech).beginn() != null && wecker.signale.get() == 3);
        uhr.stelle(0, "12:03");
        assertThat(fertig(gespraech).ersatzmodell()).isTrue();
        assertThat(uebersicht().path("letzter").path("ergebnis").asString()).isEqualTo("KEINE_ANTWORT");
        // Jetzt fehlt er wirklich, und das steht auch da.
        assertThat(llmPc().isMissingNode()).isTrue();
        assertThat(zustand().path("ersatzmodell").path("schluessel").asString()).isEqualTo("ersatzmodell.aktiv");

        int signale = wecker.signale.get();
        uhr.stelle(0, "12:30");
        assertThat(fertig(stelle("Nistkastenrechnung")).ersatzmodell()).isTrue();
        assertThat(wecker.signale).as("Noch ist Pause").hasValue(signale);

        uhr.stelle(0, "12:34");
        wecker.aufwachen = () -> pc.schlaeft = false;
        assertThat(fertig(stelle("Nistkastenrechnung")).text()).startsWith("Vom LLM.");
        assertThat(wecker.signale.get()).isGreaterThan(signale);
    }

    @Test
    void laeuftNurDasLlmNichtHilftWeckenNicht() throws Exception {
        stelleEin("null", "null");
        int port = pc.port();
        pc.close(); // Der Rechner weist Verbindungen jetzt ab, er ist also wach.
        warteBis(() -> !llm.bereit());
        assertThat(fertig(stelle("Nistkastenrechnung")).ersatzmodell()).isTrue();
        assertThat(wecker.signale).hasValue(0);
        assertThat(weckdienst.schlaeft()).isEmpty();

        aendere(post("/api/llm/wecken/test"), "", 204);
        warteBis(() -> uebersicht().path("letzter").path("schonWach").asBoolean());
        uhr.stelle(0, "12:03");
        warteBis(() -> uebersicht().path("letzter").path("ergebnis").asString().equals("OHNE_LLM"));
        assertThat(wecker.signale).hasValue(0);
        pc = new LlmAttrappe(port);
    }

    @Test
    void wartendeAufgabenWeckenGebuendeltUndNichtInDerRuhezeit() throws Exception {
        stelleEin("3", "\"18:00\"");
        schlaeftEin();
        legeAn(2);
        Thread.sleep(400);
        assertThat(wecker.signale).as("Zwei sind zu wenige").hasValue(0);
        assertThat(llmPc().path("weckenAb").asInt()).isEqualTo(3);
        assertThat(llmPc().path("taeglichUm").asString()).isEqualTo("18:00");

        uhr.stelle(0, "23:00");
        Thread.sleep(200);
        assertThat(wecker.signale)
                .as("Auch der verpasste Termin wartet das Ende der Ruhezeit ab")
                .hasValue(0);
        legeAn(1);
        Thread.sleep(400);
        assertThat(wecker.signale).hasValue(0);
        assertThat(ersatzbetrieb.ersatzBereit())
                .as("Ein schlafender PC fehlt nicht")
                .isFalse();

        wecker.aufwachen = () -> pc.schlaeft = false;
        uhr.stelle(1, "07:00");
        warteBis(() -> wecker.signale.get() > 0);
        warteBis(() -> anzahlWartende() == 0);
        assertThat(uebersicht().path("letzter").path("anlass").asString()).isEqualTo("AUFGABEN");
    }

    @Test
    void zurEingestelltenUhrzeitGenuegtEinDokument() throws Exception {
        stelleEin("3", "\"18:00\"");
        schlaeftEin();
        legeAn(1);
        Thread.sleep(300);
        assertThat(wecker.signale).hasValue(0);
        wecker.aufwachen = () -> pc.schlaeft = false;
        uhr.stelle(0, "18:00");
        warteBis(() -> anzahlWartende() == 0);

        // Einmal am Tag. Was danach kommt, wartet bis morgen.
        warteBis(() -> weckdienst.schlaeft().isEmpty() && llm.bereit());
        Thread.sleep(200);
        schlaeftEin();
        wecker.signale.set(0);
        legeAn(1);
        Thread.sleep(300);
        assertThat(wecker.signale).hasValue(0);
        uhr.stelle(1, "17:59");
        Thread.sleep(200);
        assertThat(wecker.signale).hasValue(0);
        uhr.stelle(1, "18:00");
        warteBis(() -> anzahlWartende() == 0);
    }

    /** Die Wartezeit des Ersatzmodells zählt erst ab dem Versuch und nicht, seit der PC schläft. */
    @Test
    void wachtErFuerAufgabenNichtAufUebernimmtNachEinemTagDasErsatzmodell() throws Exception {
        stelleEin("1", "\"18:00\"");
        schlaeftEin();
        uhr.stelle(3, "12:00");
        Thread.sleep(300);
        assertThat(ersatzbetrieb.fehltSeit()).isEmpty();
        assertThat(ersatzbetrieb.ersatzBereit()).isFalse();
        legeAn(1);
        warteBis(() -> wecker.signale.get() > 0);
        assertThat(ersatzbetrieb.ersatzBereit()).isFalse();
        uhr.stelle(3, "12:04");
        warteBis(() -> ersatzbetrieb.fehltSeit().isPresent());
        assertThat(ersatzbetrieb.ersatzBereit()).isFalse();
        uhr.stelle(4, "12:05");
        warteBis(ersatzbetrieb::ersatzBereit);
        pc.schlaeft = false;
        warteBis(() -> ersatzbetrieb.fehltSeit().isEmpty());
    }

    @Test
    void einstellenDarfNurDerVerwalterUndMitDemLlmVerschwindetEs() throws Exception {
        mockMvc.perform(get("/api/llm/wecken").with(angemeldet(erika, Person.Rolle.NUTZER)))
                .andExpect(status().isForbidden());
        aendere(put("/api/llm/wecken"), angaben("0", "null").replace("3c:", "ff:"), 400);
        stelleEin("10", "\"18:00\"");
        JsonNode angaben = uebersicht().path("angaben");
        assertThat(angaben.path("mac").asString()).isEqualTo(Weckattrappe.MAC);
        assertThat(angaben.path("ruheVon").asString()).isEqualTo("22:00");
        assertThat(uebersicht().path("weckerDa").asBoolean()).isTrue();
        assertThat(zustand().path("hinweise").toString()).doesNotContain("llmPc");
        assertThat(protokoll()).contains("wecken_eingestellt");

        aendere(delete("/api/llm"), "", 204);
        assertThat(uebersicht().has("angaben")).isFalse();
        assertThat(uebersicht().path("moeglich").asBoolean()).isFalse();
        aendere(put("/api/llm/wecken"), angaben("10", "\"18:00\""), 409);
        aendere(put("/api/llm"), """
                {"adresse": "%s", "modell": "probe", "ausserhalbBestaetigt": false}""".formatted(pc.adresse()), 204);
    }

    @Test
    void derPcErfaehrtWieLangeErGebrauchtWird() throws Exception {
        stelleEin("null", "null");
        assertThat(uebersicht().has("programm")).isFalse();
        String schluessel = gibProgrammAus();
        assertThat(uebersicht().has("programm")).isTrue();
        assertThat(uebersicht().path("programm").has("zuletzt")).isFalse();

        uhr.stelle(1, "12:00");
        assertThat(gebraucht(schluessel)).isFalse();
        assertThat(uebersicht().path("programm").has("zuletzt")).isTrue();

        // Eine Antwort läuft, egal wie lange.
        pc.freigabe.drainPermits();
        UUID gespraech = stelle("Was kostet der Nistkasten?");
        assertThat(gebraucht(schluessel)).isTrue();
        uhr.stelle(1, "14:00");
        assertThat(gebraucht(schluessel)).isTrue();

        // Danach gilt der Nachlauf, auch wenn das Programm das Ende der Antwort nicht mitbekam.
        uhr.stelle(1, "15:00");
        pc.freigabe.release(1_000_000);
        fertig(gespraech);
        warteBis(() -> !vorrang.gilt());
        uhr.stelle(1, "15:14");
        assertThat(gebraucht(schluessel)).isTrue();
        uhr.stelle(1, "15:16");
        assertThat(gebraucht(schluessel)).isFalse();
    }

    @Test
    void wartendeDokumenteHaltenDenPcNurWachSolangeDasLlmAntwortet() throws Exception {
        stelleEin("null", "null");
        String schluessel = gibProgrammAus();
        schlaeftEin();
        legeAn(1);
        uhr.stelle(1, "12:00");
        assertThat(gebraucht(schluessel)).isFalse();
        // Dieser Auftrag bleibt in Arbeit, ohne dass ihn jemand erledigt.
        Zugriff.alsDienst(() -> jdbc.sql("""
                        update auftrag set zustand = 'laeuft', sperre = uuidv7(), gesperrt_bis = now() + interval '1 hour'
                         where braucht_llm
                        """).update());
        pc.schlaeft = false;
        warteBis(llm::bereit);
        assertThat(gebraucht(schluessel)).isTrue();
        Zugriff.alsDienst(
                () -> jdbc.sql("delete from auftrag where braucht_llm").update());
        assertThat(gebraucht(schluessel)).isTrue();
        uhr.stelle(1, "12:30");
        assertThat(gebraucht(schluessel)).isFalse();
    }

    @Test
    void nurDasZuletztAusgegebeneProgrammErfaehrtEtwas() throws Exception {
        aendere(post("/api/llm/wecken/programm"), "", 404);
        stelleEin("null", "null");
        frageBedarf(null, 401);
        String alt = gibProgrammAus();
        String neu = gibProgrammAus();
        frageBedarf(null, 401);
        frageBedarf(alt, 401);
        frageBedarf(neu, 200);
        stelleEin("10", "\"18:00\"");
        frageBedarf(neu, 200);
        assertThat(uebersicht().path("angaben").path("nachlaufMinuten").asInt()).isEqualTo(15);
        mockMvc.perform(post("/api/llm/wecken/programm")
                        .with(angemeldet(erika, Person.Rolle.NUTZER))
                        .with(csrf()))
                .andExpect(status().isForbidden());

        aendere(delete("/api/llm/wecken"), "", 204);
        frageBedarf(neu, 401);
    }

    private String gibProgrammAus() throws Exception {
        return json.readTree(mockMvc.perform(post("/api/llm/wecken/programm")
                                .with(angemeldet(erika, Person.Rolle.VERWALTER))
                                .with(csrf()))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsByteArray())
                .path("schluessel")
                .asString();
    }

    private boolean gebraucht(String schluessel) throws Exception {
        return json.readTree(frageBedarf(schluessel, 200)).path("gebraucht").asBoolean();
    }

    /** Ohne Anmeldung, wie das Programm auf dem PC. */
    private byte[] frageBedarf(String schluessel, int erwartet) throws Exception {
        MockHttpServletRequestBuilder aufruf = get("/api/llm/bedarf");
        if (schluessel != null) {
            aufruf.header("X-Wuehlmaus-Schluessel", schluessel);
        }
        return mockMvc.perform(aufruf)
                .andExpect(status().is(erwartet))
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
    }

    private void stelleEin(String abDokumenten, String taeglichUm) throws Exception {
        aendere(put("/api/llm/wecken"), angaben(abDokumenten, taeglichUm), 204);
    }

    private static String angaben(String abDokumenten, String taeglichUm) {
        return """
                {"mac": "%s", "hoechstensMinuten": 3, "abDokumenten": %s, "taeglichUm": %s,
                 "ruheVon": "22:00", "ruheBis": "07:00"}""".formatted(Weckattrappe.MAC, abDokumenten, taeglichUm);
    }

    private void schlaeftEin() throws InterruptedException {
        pc.schlaeft = true;
        warteBis(() -> weckdienst.schlaeft().isPresent());
    }

    /** Zu Dokumenten, die es nicht gibt. Sie scheitern, sobald sie an die Reihe kommen. */
    private void legeAn(int anzahl) {
        Zugriff.alsDienst(() -> {
            for (int i = 0; i < anzahl; i++) {
                jdbc.sql("""
                                insert into auftrag (art, angaben, braucht_llm, vorrang, fruehestens_am)
                                values ('fakten_auslesen', jsonb_build_object('dokument', uuidv7()), true, 100, now())
                                """).update();
            }
            return null;
        });
    }

    /** Wie viele noch nicht an der Reihe waren. */
    private int anzahlWartende() {
        return Zugriff.alsDienst(() -> jdbc.sql("select count(*) from auftrag where braucht_llm and versuche = 0")
                .query(Integer.class)
                .single());
    }

    private List<String> protokoll() {
        return Zugriff.alsDienst(() -> jdbc.sql("select art from protokoll where person_id = ?")
                .param(erika)
                .query(String.class)
                .list());
    }

    private void aendere(MockHttpServletRequestBuilder aufruf, String inhalt, int erwartet) throws Exception {
        mockMvc.perform(aufruf.contentType(MediaType.APPLICATION_JSON)
                        .content(inhalt)
                        .with(angemeldet(erika, Person.Rolle.VERWALTER))
                        .with(csrf()))
                .andExpect(status().is(erwartet));
    }

    private JsonNode uebersicht() {
        return lies("/api/llm/wecken");
    }

    private JsonNode zustand() {
        return lies("/api/zustand");
    }

    private JsonNode llmPc() {
        return zustand().path("ersatzbetrieb").path("llmPc");
    }

    private JsonNode lies(String adresse) {
        try {
            return json.readTree(mockMvc.perform(get(adresse).with(angemeldet(erika, Person.Rolle.VERWALTER)))
                    .andReturn()
                    .getResponse()
                    .getContentAsByteArray());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private UUID stelle(String text) {
        return Zugriff.alsPerson(erika, () -> gespraeche.frage(erika, null, text))
                .id();
    }

    private Antwortlauf lauf(UUID gespraech) {
        return antworten.zu(letzte(gespraech).id()).orElseThrow();
    }

    private Weckstand weckstand(UUID gespraech) {
        try {
            var stand = lauf(gespraech).warte(true, 0, Weckstand.NICHT, Duration.ZERO);
            return stand.wecken() == null ? Weckstand.NICHT : stand.wecken();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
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
