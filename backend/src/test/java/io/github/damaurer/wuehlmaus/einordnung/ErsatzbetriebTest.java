package io.github.damaurer.wuehlmaus.einordnung;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Einzelheiten;
import io.github.damaurer.wuehlmaus.dokumente.Einordnungen.Alternative;
import io.github.damaurer.wuehlmaus.dokumente.Einordnungen.Zustand;
import io.github.damaurer.wuehlmaus.dokumente.Kategorien;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.dokumente.Verschieben;
import io.github.damaurer.wuehlmaus.dokumente.Vorschlaege;
import io.github.damaurer.wuehlmaus.dokumente.Vorschlaege.Auswahl;
import io.github.damaurer.wuehlmaus.dokumente.Zuordnungen.Grund;
import io.github.damaurer.wuehlmaus.dokumente.Zuordnungen.Grundart;
import io.github.damaurer.wuehlmaus.modelle.Ersatzbetrieb;
import io.github.damaurer.wuehlmaus.modelle.Ersatzmodell;
import io.github.damaurer.wuehlmaus.modelle.Llm;
import io.github.damaurer.wuehlmaus.modelle.LlmAttrappe;
import io.github.damaurer.wuehlmaus.personen.Person;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Ein langer Ausfall des LLM, vom Warten bis zum Nachprüfen, mit echten Dateien. Die Uhr stellt der Test. */
@SpringBootTest(
        properties = {
            "wuehlmaus.llm.nachsehen=100ms",
            "wuehlmaus.ersatzmodell.nachsehen=100ms",
            "wuehlmaus.auftraege.nachfrage=50ms",
            "wuehlmaus.eingang.takt=50ms",
            "wuehlmaus.bestand.ruhe=200ms"
        })
@AutoConfigureMockMvc
@Import({Datenbankcontainer.class, ErsatzbetriebTest.Uhr.class})
class ErsatzbetriebTest {

    /** Geht richtig, bis der Test sie vorstellt. */
    static final class Stelluhr extends Clock {

        volatile Duration vor = Duration.ZERO;

        @Override
        public ZoneId getZone() {
            return ZoneId.of("Europe/Berlin");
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

    private static final Duration FAST_EIN_TAG = Duration.ofHours(24).minusMinutes(5);
    private static final Duration UEBER_EIN_TAG = Duration.ofHours(24).plusMinutes(1);

    @TempDir
    private static Path ablage;

    private static LlmAttrappe ersatz;

    @DynamicPropertySource
    static void angaben(DynamicPropertyRegistry angaben) {
        angaben.add("wuehlmaus.ablage", ablage::toString);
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
    private Ersatzbetrieb ersatzbetrieb;

    @Autowired
    private Einordnung einordnung;

    @Autowired
    private Dokumente dokumente;

    @Autowired
    private Kategorien kategorien;

    @Autowired
    private Vorschlaege vorschlaege;

    @Autowired
    private Verschieben verschieben;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private TransactionTemplate transaktion;

    @Autowired
    private JsonMapper json;

    @Autowired
    private Stelluhr uhr;

    private Testdokumente daten;
    private UUID erika;
    private LlmAttrappe server;
    /** Steht in jedem Inhalt und Dateinamen, damit sich die Tests nicht ins Gehege kommen. */
    private String marke;

    @BeforeEach
    void starte() throws Exception {
        uhr.vor = Duration.ZERO;
        daten = new Testdokumente(jdbc);
        marke = UUID.randomUUID().toString().substring(0, 8);
        // Den Dateien im Eingang fehlt sonst ein Verwalter, dem sie gehören.
        erika = Zugriff.alsDienst(() -> {
            jdbc.sql("""
                            insert into person (anmeldename, name, passwort_hash, rolle)
                            values ('erika', 'Erika', 'hash', 'verwalter') on conflict do nothing
                            """).update();
            return jdbc.sql("select id from person where anmeldename = 'erika'")
                    .query(UUID.class)
                    .single();
        });
        ersatz.letzteEinordnung = null;
        antworte(ersatz, "Bank", "keine", 2025);
        ersatz.fehlerBeimAntworten = 0;
        warteBis(ersatzmodell::bereit);
        warteBis(() -> Files.isDirectory(ablage.resolve("Eingang")));
        // Nach dem Start läuft sie einmal von selbst. Mit vorgestellter Uhr nähme sie sonst mitten im Test etwas an.
        warteBis(() ->
                anzahl("select count(*) from auftrag where art = 'vorschlaege_annehmen' and zustand = ?", "fertig")
                        > 0);
        server = new LlmAttrappe();
        antworte(server, "Steuern", "keine", 2025);
        mockMvc.perform(put("/api/llm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"adresse\": \"" + server.adresse()
                                + "\", \"modell\": \"probe\", \"ausserhalbBestaetigt\": false}")
                        .with(angemeldet(erika, Person.Rolle.VERWALTER))
                        .with(csrf()))
                .andExpect(status().isNoContent());
        warteBis(() -> llm.bereit() && ersatzbetrieb.fehltSeit().isEmpty());
    }

    @AfterEach
    void beende() {
        server.close();
    }

    @Test
    void ausfallUebernahmeRueckkehrUndNachholen() throws Exception {
        assertThat(zustand().has("ersatzbetrieb")).isFalse();
        int port = faelltAus();
        Instant seit = ersatzbetrieb.fehltSeit().orElseThrow();
        assertThat(seit).isCloseTo(Instant.now(), within(10, ChronoUnit.SECONDS));

        // Erst wird gewartet. Was Muster finden, ist trotzdem sofort da.
        UUID dokument = liefereEin();
        warteBis(() -> anzahl("select count(*) from fakt where dokument_id = ?::uuid and art = 'iban'", dokument) == 1);
        warteBis(() -> wartende("fakten_auslesen", dokument) == 1);
        uhr.vor = FAST_EIN_TAG;
        Thread.sleep(500);
        assertThat(wartende("dokument_einordnen", dokument)).isOne();
        assertThat(einzelheiten(dokument).einordnung()).isNull();
        assertThat(ersatz.letzteEinordnung).isNull();
        JsonNode stand = zustand().path("ersatzbetrieb");
        assertThat(Instant.parse(stand.path("fehltSeit").asString())).isEqualTo(seit);
        assertThat(Instant.parse(stand.path("uebernimmtAb").asString())).isEqualTo(seit.plus(Duration.ofHours(24)));
        assertThat(stand.path("uebernommen").asBoolean()).isFalse();
        assertThat(stand.path("einordnen").asInt()).isPositive();
        assertThat(stand.path("auslesen").asInt()).isPositive();

        // Nach der Wartezeit ordnet das Ersatzmodell ein, die Fakten warten weiter.
        uhr.vor = UEBER_EIN_TAG;
        warteBis(() -> einzelheiten(dokument).einordnung() != null);
        var vorlaeufig = einzelheiten(dokument).einordnung();
        assertThat(einzelheiten(dokument).ordner()).containsExactly("Erika", "Bank", "2025");
        assertThat(vorlaeufig.zustand()).isEqualTo(Zustand.VORGESCHLAGEN);
        assertThat(vorlaeufig.unsicher()).isTrue();
        assertThat(vorlaeufig.gruende()).contains(new Grund(Grundart.ERSATZMODELL, null));
        String pfad = warteAufArchiv(dokument);
        assertThat(pfad).startsWith("Archiv/Erika/Bank/2025/");
        assertThat(wartende("einordnung_nachpruefen", dokument)).isOne();
        assertThat(wartende("fakten_auslesen", dokument)).isOne();
        stand = zustand().path("ersatzbetrieb");
        assertThat(stand.path("uebernommen").asBoolean()).isTrue();
        assertThat(stand.path("nachpruefen").asInt()).isPositive();

        // Zurück am dritten Tag: Das LLM holt alles nach und ist anderer Meinung, bewegt aber nichts.
        uhr.vor = Duration.ofDays(3);
        kehrtZurueck(port);
        warteBis(() -> wartende("einordnung_nachpruefen", dokument) == 0);
        warteBis(() -> wartende("fakten_auslesen", dokument) == 0);
        assertThat(ersatzbetrieb.fehltSeit()).isEmpty();
        assertThat(zustand().has("ersatzbetrieb")).isFalse();
        var nachgeprueft = einzelheiten(dokument).einordnung();
        assertThat(einzelheiten(dokument).ordner()).containsExactly("Erika", "Bank", "2025");
        assertThat(nachgeprueft.id()).isNotEqualTo(vorlaeufig.id());
        assertThat(nachgeprueft.zustand()).isEqualTo(Zustand.VORGESCHLAGEN);
        assertThat(nachgeprueft.fristBis())
                .isCloseTo(Instant.now().plus(Duration.ofDays(10)), within(1, ChronoUnit.MINUTES));
        assertThat(nachgeprueft.gruende().getFirst()).isEqualTo(new Grund(Grundart.ANDERS_NACHGEPRUEFT, null));
        assertThat(nachgeprueft.gruende()).doesNotContain(new Grund(Grundart.ERSATZMODELL, null));
        assertThat(nachgeprueft.alternativen().getFirst()).isEqualTo(new Alternative(erika, "Erika", "Steuern", 2025));
        assertThat(jdbcWert(
                        "select string_agg(art, ',' order by id) from protokoll where dokument_id = ?::uuid"
                                + " and art like 'einordnung%'",
                        dokument))
                .isEqualTo("einordnung_nachgeprueft");

        // Auch wenn niemand etwas sagt, bleibt die Datei nach der Frist, wo sie ist.
        uhr.vor = Duration.ofDays(11);
        nimmAbgelaufeneAn();
        assertThat(einzelheiten(dokument).einordnung().zustand()).isEqualTo(Zustand.AUTOMATISCH);
        assertThat(einzelheiten(dokument).ordner()).containsExactly("Erika", "Bank", "2025");
        assertThat(wartende("dokument_ablegen", dokument)).isZero();
        assertThat(pfad(dokument)).isEqualTo(pfad);
        assertThat(ablage.resolve(pfad)).exists();
    }

    @Test
    void werZustimmtVerschiebtDieDatei() throws Exception {
        UUID dokument = vomErsatzmodellEingeordnet();
        String pfad = warteAufArchiv(dokument);
        kehrtZurueck(server.port());
        warteBis(() -> wartende("einordnung_nachpruefen", dokument) == 0);
        assertThat(pfad(dokument)).isEqualTo(pfad);

        Alternative besser = einzelheiten(dokument).einordnung().alternativen().getFirst();
        UUID id = einzelheiten(dokument).einordnung().id();
        Zugriff.alsPerson(erika, () -> {
            verschieben.verschiebe(
                    erika,
                    List.of(new Auswahl(daten.nummer(dokument), id)),
                    new Verschieben.Ziel(
                            new Verschieben.Besitz(besser.besitzerId()),
                            kategorien.finde(besser.kategorie()).orElseThrow(),
                            besser.jahr()),
                    true);
            return true;
        });
        warteBis(() -> pfad(dokument).startsWith("Archiv/Erika/Steuern/2025/"));
    }

    /** Findet das LLM kein Jahr, ist das kein Grund, das vorhandene anzuzweifeln. */
    @ParameterizedTest
    @ValueSource(ints = {2025, 0})
    void istDasLlmDerselbenMeinungBleibtDieEinordnungBestehen(int jahr) throws Exception {
        UUID dokument = vomErsatzmodellEingeordnet();
        var vorher = einzelheiten(dokument).einordnung();
        String pfad = warteAufArchiv(dokument);
        LlmAttrappe zurueck = new LlmAttrappe(server.port());
        server = zurueck;
        antworte(server, "Bank", "Steuern", jahr);
        warteBis(() -> wartende("einordnung_nachpruefen", dokument) == 0);
        var nachher = einzelheiten(dokument).einordnung();
        assertThat(nachher.id()).isEqualTo(vorher.id());
        assertThat(nachher.fristBis()).isEqualTo(vorher.fristBis());
        assertThat(nachher.unsicher()).isEqualTo(jahr == 0);
        assertThat(nachher.gruende())
                .extracting(Grund::art)
                .doesNotContain(Grundart.ERSATZMODELL, Grundart.ANDERS_NACHGEPRUEFT);
        assertThat(nachher.alternativen()).extracting(Alternative::kategorie).containsExactly("Steuern");
        assertThat(jdbcWert("select datum::text from dokument where id = ?::uuid", dokument))
                .isEqualTo("2025-08-03");
        assertThat(pfad(dokument)).isEqualTo(pfad);
        assertThat(wartende("dokument_ablegen", dokument)).isZero();
    }

    @Test
    void wasEinMenschBestaetigtHatPrueftNiemandNach() throws Exception {
        UUID dokument = vomErsatzmodellEingeordnet();
        UUID id = einzelheiten(dokument).einordnung().id();
        Zugriff.alsPerson(erika, () -> {
            vorschlaege.bestaetige(erika, List.of(new Auswahl(daten.nummer(dokument), id)));
            return true;
        });
        kehrtZurueck(server.port());
        warteBis(() -> wartende("einordnung_nachpruefen", dokument) == 0);
        assertThat(einzelheiten(dokument).einordnung().id()).isEqualTo(id);
        assertThat(einzelheiten(dokument).einordnung().zustand()).isEqualTo(Zustand.BESTAETIGT);
        assertThat(server.letzteEinordnung).as("Dafür braucht es kein LLM").isNull();
    }

    @Test
    void ohneEingestelltesLlmWartetNiemand() throws Exception {
        mockMvc.perform(delete("/api/llm")
                        .with(angemeldet(erika, Person.Rolle.VERWALTER))
                        .with(csrf()))
                .andExpect(status().isNoContent());
        warteBis(ersatzbetrieb::ersatzBereit);
        UUID dokument = liefereEin();
        warteBis(() -> einzelheiten(dokument).einordnung() != null);
        assertThat(einzelheiten(dokument).ordner()).containsExactly("Erika", "Bank", "2025");
        JsonNode stand = zustand().path("ersatzbetrieb");
        assertThat(stand.has("fehltSeit")).isFalse();
        assertThat(stand.has("uebernimmtAb")).isFalse();
        assertThat(stand.path("uebernommen").asBoolean()).isTrue();
        int vorher = stand.path("nachpruefen").asInt();
        assertThat(vorher).isPositive();

        // Dass es verborgene Dokumente gibt, verrät die Anzahl nicht.
        daten.beschraenkeDokument(dokument, daten.person("Max"));
        assertThat(zustand().path("ersatzbetrieb").path("nachpruefen").asInt()).isEqualTo(vorher - 1);
    }

    /** Sonst wäre das Dokument nach fünf Versuchen vergessen. */
    @Test
    void schafftEsAuchDasErsatzmodellNichtWartetDasDokumentAufDasLlm() throws Exception {
        ersatz.fehlerBeimAntworten = 500;
        int port = faelltAus();
        UUID dokument = liefereEin();
        warteBis(() -> wartende("dokument_einordnen", dokument) == 1);
        uhr.vor = UEBER_EIN_TAG;
        Auftrag letzter =
                new Auftrag(UUID.randomUUID(), Einordnung.NAME, Map.of(Einordnung.DOKUMENT, dokument.toString()), 5);
        warteBis(ersatzbetrieb::ersatzBereit);
        fuehreAus(einordnung, letzter);
        assertThat(wartende("einordnung_nachpruefen", dokument)).isOne();
        Zugriff.alsDienst(() -> jdbc.sql("delete from auftrag where art = ? and angaben ->> 'dokument' = ?")
                .params(Einordnung.NAME, dokument.toString())
                .update());

        kehrtZurueck(port);
        warteBis(() -> einzelheiten(dokument).einordnung() != null);
        assertThat(einzelheiten(dokument).ordner()).containsExactly("Erika", "Steuern", "2025");
        assertThat(einzelheiten(dokument).einordnung().unsicher()).isFalse();
    }

    /** Danach fehlt das LLM noch, der frühere Server ist beendet. */
    private UUID vomErsatzmodellEingeordnet() throws Exception {
        faelltAus();
        uhr.vor = UEBER_EIN_TAG;
        UUID dokument = liefereEin();
        warteBis(() -> einzelheiten(dokument).einordnung() != null);
        assertThat(einzelheiten(dokument).ordner()).containsExactly("Erika", "Bank", "2025");
        return dokument;
    }

    private int faelltAus() throws Exception {
        int port = server.port();
        server.close();
        warteBis(() -> ersatzbetrieb.fehltSeit().isPresent());
        return port;
    }

    private void kehrtZurueck(int port) throws Exception {
        LlmAttrappe zurueck = new LlmAttrappe(port);
        antworte(zurueck, "Steuern", "keine", 2025);
        server = zurueck;
        warteBis(llm::bereit);
    }

    private static void antworte(LlmAttrappe modell, String kategorie, String alternative, int jahr) {
        modell.einordnung = """
                {"art": "Brief", "absender": "", "datum": "%s", "titel": "", "besitzer": "Erika", "stelle": "",
                 "kategorie": "%s", "alternative": "%s", "jahr": %d, "sicher": true}
                """.formatted(jahr == 0 ? "" : "2025-08-03", kategorie, alternative, jahr);
    }

    /** Legt eine Datei in den Eingang und wartet, bis die Wühlmaus sie gelesen hat. */
    private UUID liefereEin() throws Exception {
        String datei = "Brief " + marke + ".txt";
        Files.writeString(
                ablage.resolve("Eingang").resolve(datei),
                "Brief an Erika vom 3.8.2025, Zeichen " + marke + "\nKonto DE89 3704 0044 0532 0130 00\n");
        warteBis(() -> anzahl("select count(*) from datei where pfad like '%' || ?", datei) == 1);
        UUID dokument = Zugriff.alsDienst(() -> jdbc.sql("select dokument_id from datei where pfad like '%' || ?")
                .param(datei)
                .query(UUID.class)
                .single());
        warteBis(() -> anzahl(
                        "select count(*) from auftrag where art = 'dokument_einordnen' and angaben ->> 'dokument' = ?",
                        dokument)
                == 1);
        return dokument;
    }

    private String warteAufArchiv(UUID dokument) throws Exception {
        warteBis(() -> pfad(dokument).startsWith("Archiv/") && wartende("dokument_ablegen", dokument) == 0);
        return pfad(dokument);
    }

    private void nimmAbgelaufeneAn() throws Exception {
        fuehreAus(vorschlaege, new Auftrag(UUID.randomUUID(), "vorschlaege_annehmen", Map.of(), 1));
    }

    private void fuehreAus(Auftragsart art, Auftrag auftrag) throws Exception {
        Zugriff.alsDienst(() -> {
            Auftragsart.Abschluss abschluss = art.fuehreAus(auftrag);
            transaktion.executeWithoutResult(status -> abschluss.speichere());
            return true;
        });
    }

    private JsonNode zustand() throws Exception {
        return json.readTree(mockMvc.perform(get("/api/zustand").with(angemeldet(erika, Person.Rolle.VERWALTER)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
    }

    private Einzelheiten einzelheiten(UUID dokument) {
        return Zugriff.alsPerson(erika, () -> dokumente.einzelheiten(erika, daten.nummer(dokument)));
    }

    private String pfad(UUID dokument) {
        return jdbcWert("select pfad from datei where dokument_id = ?::uuid", dokument);
    }

    private long wartende(String art, UUID dokument) {
        return Zugriff.alsDienst(() ->
                jdbc.sql("""
                        select count(*) from auftrag
                         where art = ? and angaben ->> 'dokument' = ? and zustand in ('bereit', 'laeuft')
                        """).params(art, dokument.toString()).query(Long.class).single());
    }

    private long anzahl(String abfrage, Object wert) {
        return Long.parseLong(jdbcWert(abfrage, wert));
    }

    private String jdbcWert(String abfrage, Object wert) {
        return Zugriff.alsDienst(() ->
                jdbc.sql(abfrage).param(wert.toString()).query(String.class).single());
    }

    private static void warteBis(BooleanSupplier bedingung) throws InterruptedException {
        long bis = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (!bedingung.getAsBoolean()) {
            assertThat(System.nanoTime()).as("Es dauert zu lange").isLessThan(bis);
            Thread.sleep(20);
        }
    }
}
