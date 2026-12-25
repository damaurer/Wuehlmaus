package io.github.damaurer.wuehlmaus.einlesen;

import static io.github.damaurer.wuehlmaus.einlesen.BestandTest.warteBis;
import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.ablage.Bestandsordner;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Einzelheiten;
import io.github.damaurer.wuehlmaus.dokumente.Originale;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.dokumente.Umsortierungslauf;
import io.github.damaurer.wuehlmaus.dokumente.Zuordnungen;
import io.github.damaurer.wuehlmaus.dokumente.Zuordnungen.Vorschlag;
import io.github.damaurer.wuehlmaus.dokumente.Zuordnungen.Ziel;
import io.github.damaurer.wuehlmaus.personen.Person;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Der Bestand zieht nach einer Vorschau um und wieder zurück, über die API und in echten Ordnern. Die Überwachung
 * läuft dabei mit, sie darf nichts davon für neue oder verschwundene Dokumente halten.
 */
@SpringBootTest(
        properties = {
            "wuehlmaus.bestand.takt=100ms",
            "wuehlmaus.bestand.durchsicht=300ms",
            "wuehlmaus.bestand.ruhe=100ms",
            "wuehlmaus.eingang.takt=100ms",
            "wuehlmaus.auftraege.nachfrage=50ms"
        })
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class UmsortierungTest {

    private static final String ADRESSE = "/api/umsortierung";
    private static final String BANK_2025 = "Archiv/Gemeinsam/Bank/2025";

    /** Wie weit der Umzug einer Datei war, als die Anwendung abstürzte. Eingetragen war er schon. */
    enum Abbruch {
        VOR_DER_KOPIE,
        LEERER_PLATZHALTER,
        KOPIE_NEBEN_DEM_ORIGINAL,
        VOR_DEM_ABSCHLUSS
    }

    /** Was eine Datei ausmacht. Bei Ordnern fehlen Inhalt und Zeit, die ändert sich mit jeder Datei darin. */
    private record Zustand(
            String rechte,
            @Nullable String inhalt,
            @Nullable FileTime geaendert) {}

    @TempDir
    private static Path bestand;

    @TempDir
    private static Path ablage;

    @DynamicPropertySource
    static void ordner(DynamicPropertyRegistry angaben) {
        angaben.add("wuehlmaus.bestand.ordner", bestand::toString);
        angaben.add("wuehlmaus.ablage", ablage::toString);
        angaben.add("wuehlmaus.auf-dem-geraet.bestand", () -> "/mnt/alte dokumente");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper json;

    @Autowired
    private TransactionTemplate transaktion;

    @Autowired
    private Zuordnungen zuordnungen;

    @Autowired
    private Dokumente dokumente;

    @Autowired
    private Originale originale;

    @Autowired
    private Umsortierungslauf lauf;

    @MockitoSpyBean
    private Bestandsordner bestandsordner;

    @Autowired
    private Bestandsueberwachung bestandsueberwachung;

    @Autowired
    private Durchsicht durchsicht;

    @Autowired
    private Eingangsueberwachung eingangsueberwachung;

    @Autowired
    @Qualifier("arbeiter")
    private SmartLifecycle arbeiter;

    private Testdokumente daten;
    private UUID verwalter;

    /** Jeder Test beginnt mit zwei leeren Ordnern und ohne Dokumente. */
    @BeforeEach
    void beginne() throws Exception {
        daten = new Testdokumente(jdbc);
        verwalter = dienst(() -> {
            jdbc.sql("""
                            insert into person (anmeldename, name, passwort_hash, rolle)
                            values ('erika', 'Erika', 'hash', 'verwalter') on conflict do nothing
                            """).update();
            return jdbc.sql("select id from person where anmeldename = 'erika'")
                    .query(UUID.class)
                    .single();
        });
        bestandsueberwachung.stop();
        eingangsueberwachung.stop();
        arbeiter.stop();
        dienst(() -> transaktion.execute(status -> {
            for (String tabelle : List.of("umsortierung", "dateibewegung", "auftrag", "fund", "dokument")) {
                jdbc.sql("delete from " + tabelle).update();
            }
            return true;
        }));
        leere(bestand);
        for (String ordner : List.of("Archiv", "Beschränkt", "Duplikate", "Intern", "Eingang")) {
            if (Files.exists(ablage.resolve(ordner))) {
                leere(ablage.resolve(ordner));
            }
        }
        // Ein leerer Bestand gilt als nicht erreichbar.
        lege("immer da.txt", "immer da");
        arbeiter.start();
        eingangsueberwachung.start();
        bestandsueberwachung.start();
    }

    @Test
    void ohneFreigabeAendertSichKeineDatei() throws Exception {
        testbestand();
        Map<String, Zustand> vorher = stand(bestand);
        Map<String, Zustand> ablageVorher = stand(ablage);

        JsonNode vorschau = erstelleVorschau();
        assertThat(vorschau.path("offen").asInt()).isEqualTo(anzahlImBestand());
        assertThat(ordner("NEU")).containsEntry(BANK_2025, 3).containsEntry("Duplikate", 1);
        assertThat(ordner("ALT")).containsEntry("", 2).containsEntry("Alt/Konto", 3);
        sende("PUT", "/auswahl", Map.of("ordner", "Alt/Konto", "nach", "ALT", "ausgenommen", true), 204);
        sende("PUT", "/auswahl", Map.of("ordner", BANK_2025, "nach", "NEU", "ausgenommen", false), 204);
        erstelleVorschau();
        sende("DELETE", "", null, 204);
        assertThat(lage().has("aktuell")).isFalse();
        erstelleVorschau();
        // Auch die laufende Überwachung hatte jetzt Zeit, etwas anzustellen.
        Thread.sleep(700);

        assertThat(stand(bestand)).isEqualTo(vorher);
        assertThat(stand(ablage)).isEqualTo(ablageVorher);
    }

    @Test
    void nachDerRuecknahmeIstDerTestbestandDateiFuerDateiWieVorher() throws Exception {
        testbestand();
        Map<String, Zustand> vorher = stand(bestand);
        List<UUID> alle = alleDokumente();
        int anzahl = anzahlImBestand();
        JsonNode vorschau = erstelleVorschau();
        Map<String, String> geplant = wege(vorschau);

        gibFrei(vorschau);
        JsonNode fertig = warteAufPhase("FERTIG");

        assertThat(fertig.path("verschoben").asInt()).isEqualTo(anzahl);
        assertThat(fertig.path("geblieben").asInt()).isZero();
        assertThat(dateien(bestand)).containsExactly(".wuehlmaus-bestand");
        assertThat(stand(ablage).keySet()).containsAll(geplant.values());
        geplant.forEach((von, nach) ->
                assertThat(stand(ablage).get(nach)).as(von + " > " + nach).isEqualTo(vorher.get(von)));
        warteAufDurchsicht();
        assertThat(alleDokumente()).isEqualTo(alle);
        assertThat(zahl("select count(*) from datei where vermisst_seit is not null or ablage_id is null"))
                .isZero();
        for (UUID dokument : alle) {
            assertThat(lies(dokument)).isNotEmpty();
        }

        sende("POST", "/" + fertig.path("id").asString() + "/ruecknahme", null, 204);
        JsonNode zurueck = warteAufPhase("ZURUECKGENOMMEN");

        assertThat(zurueck.path("zurueckgelegt").asInt()).isEqualTo(anzahl);
        assertThat(stand(bestand)).isEqualTo(vorher);
        assertThat(dateien(ablage)).isEmpty();
        warteAufDurchsicht();
        assertThat(alleDokumente()).isEqualTo(alle);
        assertThat(zahl("select count(*) from datei where vermisst_seit is not null or ablage_id is not null"))
                .isZero();
        assertThat(stand(bestand)).isEqualTo(vorher);
        // Danach geht alles noch einmal.
        gibFrei(erstelleVorschau());
        assertThat(warteAufPhase("FERTIG").path("verschoben").asInt()).isEqualTo(anzahl);
    }

    @Test
    void ausgenommenesBleibtAuchInDerNaechstenVorschau() throws Exception {
        lege("Konto/a.txt", "a");
        lege("Konto/b.txt", "b");
        lege("Strom/c.txt", "c");
        lege("Strom/d.txt", "d");
        for (String pfad : List.of("Konto/a.txt", "Konto/b.txt", "Strom/c.txt", "Strom/d.txt")) {
            ordneZu(pfad, "Bank", "Titel " + pfad.charAt(6), 2025);
        }
        erstelleVorschau();
        String c = liste("ALT", "Strom").get(0).path("id").asString();
        sende("PUT", "/auswahl", Map.of("ordner", "Konto", "nach", "ALT", "ausgenommen", true), 204);
        sende("PUT", "/auswahl", Map.of("datei", c, "nach", "ALT", "ausgenommen", true), 204);
        JsonNode vorschau = erstelleVorschau();
        assertThat(vorschau.path("offen").asInt()).isOne();
        assertThat(vorschau.path("ausgenommen").asInt()).isEqualTo(3);

        gibFrei(vorschau);
        warteAufPhase("FERTIG");

        assertThat(dateien(bestand)).contains("Konto/a.txt", "Konto/b.txt", "Strom/c.txt");
        assertThat(dateien(ablage)).hasSize(1);
        assertThat(erstelleVorschau().path("ausgenommen").asInt()).isEqualTo(3);
    }

    @Test
    void anhaltenFortsetzenUndMittendrinZuruecknehmen() throws Exception {
        testbestand();
        Map<String, Zustand> vorher = stand(bestand);
        int anzahl = anzahlImBestand();
        JsonNode vorschau = erstelleVorschau();
        arbeiter.stop();
        gibFrei(vorschau);
        // Genau ein Schub
        fuehreEinenSchubAus();
        assertThat(aktuell().path("verschoben").asInt()).isEqualTo(50);

        sende("POST", "/anhalten", null, 204);
        assertThat(aktuell().path("angehalten").asBoolean()).isTrue();
        assertThat(aktuell().has("grund")).isFalse();
        fuehreEinenSchubAus();
        assertThat(aktuell().path("verschoben").asInt()).isEqualTo(50);
        assertThat(aktuell().path("offen").asInt()).isEqualTo(anzahl - 50);
        sende("POST", "", null, 409);

        arbeiter.start();
        sende("POST", "/fortsetzen", null, 204);
        assertThat(warteAufPhase("FERTIG").path("verschoben").asInt()).isEqualTo(anzahl);

        nimmZurueck();
        JsonNode neu = erstelleVorschau();
        arbeiter.stop();
        gibFrei(neu);
        fuehreEinenSchubAus();
        sende("POST", "/anhalten", null, 204);
        arbeiter.start();
        nimmZurueck();
        assertThat(stand(bestand)).isEqualTo(vorher);
        assertThat(dateien(ablage)).isEmpty();
    }

    @ParameterizedTest
    @EnumSource
    void einAbbruchVerliertUndVerdoppeltNichts(Abbruch abbruch) throws Exception {
        lege("Konto/Brief.txt", "Brief");
        ordneZu("Konto/Brief.txt", "Bank", "Brief", 2025);
        Map<String, Zustand> vorher = stand(bestand);
        JsonNode vorschau = erstelleVorschau();
        String nach = wege(vorschau).get("Konto/Brief.txt");
        arbeiter.stop();
        gibFrei(vorschau);
        brichAb(abbruch, false, "Konto/Brief.txt", nach);
        arbeiter.start();

        assertThat(warteAufPhase("FERTIG").path("verschoben").asInt()).isOne();
        assertThat(dateien(bestand)).containsExactly(".wuehlmaus-bestand", "immer da.txt");
        assertThat(dateien(ablage)).containsExactly(nach);
        assertThat(stand(ablage).get(nach)).isEqualTo(vorher.get("Konto/Brief.txt"));

        arbeiter.stop();
        sende("POST", "/" + aktuell().path("id").asString() + "/ruecknahme", null, 204);
        brichAb(abbruch, true, nach, "Konto/Brief.txt");
        arbeiter.start();

        warteAufPhase("ZURUECKGENOMMEN");
        assertThat(stand(bestand)).isEqualTo(vorher);
        assertThat(dateien(ablage)).isEmpty();
    }

    @ParameterizedTest
    @EnumSource
    void auchNachEinemAbbruchKommtAllesZurueck(Abbruch abbruch) throws Exception {
        lege("Konto/Brief.txt", "Brief");
        ordneZu("Konto/Brief.txt", "Bank", "Brief", 2025);
        Map<String, Zustand> vorher = stand(bestand);
        JsonNode vorschau = erstelleVorschau();
        arbeiter.stop();
        gibFrei(vorschau);
        brichAb(abbruch, false, "Konto/Brief.txt", BANK_2025 + "/Brief.txt");
        sende("POST", "/" + aktuell().path("id").asString() + "/ruecknahme", null, 204);
        arbeiter.start();

        warteAufPhase("ZURUECKGENOMMEN");
        assertThat(stand(bestand)).isEqualTo(vorher);
        assertThat(dateien(ablage)).isEmpty();
    }

    @Test
    void wasSichSeitDerVorschauGeaendertHatBleibtLiegen() throws Exception {
        for (String name : List.of("anders", "umgeordnet", "fehlt", "gut")) {
            lege("Konto/" + name + ".txt", name);
            ordneZu("Konto/" + name + ".txt", "Bank", name, 2025);
        }
        JsonNode vorschau = erstelleVorschau();
        ordneZu("Konto/umgeordnet.txt", "Energie", "umgeordnet", 2025);
        bestandsueberwachung.stop();
        Files.writeString(bestand.resolve("Konto/anders.txt"), "inzwischen anders");
        Files.delete(bestand.resolve("Konto/fehlt.txt"));

        gibFrei(vorschau);
        JsonNode fertig = warteAufPhase("FERTIG");

        assertThat(fertig.path("verschoben").asInt()).isOne();
        assertThat(gebliebene(fertig))
                .isEqualTo(Map.of(
                        "Konto/anders.txt",
                        "GEAENDERT",
                        "Konto/umgeordnet.txt",
                        "ANDERER_ORDNER",
                        "Konto/fehlt.txt",
                        "FEHLT"));
        assertThat(Files.readString(bestand.resolve("Konto/anders.txt"))).isEqualTo("inzwischen anders");
        assertThat(dateien(ablage)).containsExactly(BANK_2025 + "/2025-03-01 Musterbank - gut.txt");
        assertThat(ordnerNachNeuerVorschau()).containsKey("Archiv/Gemeinsam/Energie/2025");
    }

    @Test
    void wasNichtZurueckKannVersuchtEsSpaeterNochEinmal() throws Exception {
        for (String name : List.of("belegt", "beschraenkt", "gut")) {
            lege("Konto/" + name + ".txt", name);
            ordneZu("Konto/" + name + ".txt", "Bank", name, 2025);
        }
        Map<String, Zustand> vorher = stand(bestand);
        UUID beschraenkt = dokument("Konto/beschraenkt.txt");
        gibFrei(erstelleVorschau());
        warteAufPhase("FERTIG");
        bestandsueberwachung.stop();
        Files.writeString(bestand.resolve("Konto/belegt.txt"), "etwas anderes");
        daten.beschraenkeDokument(beschraenkt, verwalter);

        nimmZurueck();

        assertThat(gebliebene(aktuell()))
                .isEqualTo(Map.of("Konto/belegt.txt", "BELEGT", "Konto/beschraenkt.txt", "BESCHRAENKT"));
        assertThat(Files.readString(bestand.resolve("Konto/belegt.txt"))).isEqualTo("etwas anderes");
        assertThat(Files.exists(bestand.resolve("Konto/beschraenkt.txt"))).isFalse();
        assertThat(Files.exists(bestand.resolve(".wuehlmaus-bestand"))).isTrue();

        Files.delete(bestand.resolve("Konto/belegt.txt"));
        dienst(() -> jdbc.sql("update dokument set beschraenkt_selbst = false where id = ?")
                .param(beschraenkt)
                .update());
        nimmZurueck();
        assertThat(stand(bestand)).isEqualTo(vorher);
    }

    @Test
    void liegtUnterDemNeuenNamenSchonEtwasBekommtDieDateiEineNummer() throws Exception {
        lege("a.txt", "a");
        ordneZu("a.txt", "Bank", "Auszug", 2025);
        JsonNode vorschau = erstelleVorschau();
        String nach = wege(vorschau).get("a.txt");
        Files.createDirectories(ablage.resolve(nach).getParent());
        Files.writeString(ablage.resolve(nach), "von Hand hineingelegt");

        gibFrei(vorschau);
        warteAufPhase("FERTIG");

        assertThat(Files.readString(ablage.resolve(nach))).isEqualTo("von Hand hineingelegt");
        assertThat(Files.readString(ablage.resolve(nach.replace(".txt", " (2).txt"))))
                .isEqualTo("a");
        nimmZurueck();
        assertThat(dateien(bestand)).containsExactly("a.txt", "immer da.txt");
        assertThat(dateien(ablage)).containsExactly(nach);
    }

    @Test
    void wasDerVerwalterNichtSehenDarfKommtNichtVorUndBleibt() throws Exception {
        UUID andere = daten.person("Max");
        lege("Konto/geheim.txt", "geheim");
        lege("Konto/später.txt", "später");
        lege("Konto/offen.txt", "offen");
        for (String name : List.of("geheim", "später", "offen")) {
            ordneZu("Konto/" + name + ".txt", "Bank", name, 2025);
        }
        daten.beschraenkeDokument(dokument("Konto/geheim.txt"), andere);

        JsonNode vorschau = erstelleVorschau();
        assertThat(vorschau.path("offen").asInt()).isEqualTo(2);
        assertThat(sende("GET", "/dateien?nach=ALT&ordner=Konto", null, 200)).doesNotContain("geheim");
        assertThat(ordner("NEU")).isEqualTo(Map.of(BANK_2025, 2));
        // Erst danach beschränkt: Auch die Freigabe gilt nur für das, was noch zu sehen ist.
        daten.beschraenkeDokument(dokument("Konto/später.txt"), andere);
        assertThat(ordner("ALT")).isEqualTo(Map.of("Konto", 1));
        gibFrei(aktuell());
        JsonNode fertig = warteAufPhase("FERTIG");

        assertThat(fertig.path("verschoben").asInt()).isOne();
        assertThat(fertig.path("geblieben").asInt()).isZero();
        assertThat(dateien(bestand)).contains("Konto/geheim.txt", "Konto/später.txt");
    }

    @Test
    void freigegebenIstNurWasManVorSichHat() throws Exception {
        lege("a.txt", "a");
        lege("b.txt", "b");
        ordneZu("a.txt", "Bank", "a", 2025);
        ordneZu("b.txt", "Bank", "b", 2025);
        JsonNode vorschau = erstelleVorschau();
        String freigabe = "/" + vorschau.path("id").asString() + "/freigabe";
        sende("PUT", "/auswahl", Map.of("ordner", "", "nach", "ALT", "ausgenommen", true), 204);
        sende("POST", freigabe, Map.of("dateien", 2), 412);
        sende("POST", freigabe, Map.of("dateien", 0), 409);
        sende("PUT", "/auswahl", Map.of("ordner", "", "nach", "ALT", "ausgenommen", false), 204);
        sende("POST", "/" + UUID.randomUUID() + "/freigabe", Map.of("dateien", 2), 412);

        doReturn(false).when(bestandsordner).beschreibbar();
        assertThat(lage().path("zeile").asString()).isEqualTo("WUEHLMAUS_BESTAND_RECHTE=rw");
        assertThat(lage().path("befehle").get(0).asString())
                .isEqualTo(
                        "sudo setfacl -R -m \"u:10001:rwX,d:u:10001:rwX,d:u:$(stat -c %u '/mnt/alte dokumente'):rwX\""
                                + " '/mnt/alte dokumente'");
        sende("POST", freigabe, Map.of("dateien", 2), 409);
        assertThat(aktuell().path("phase").asString()).isEqualTo("VORSCHAU");
        assertThat(dateien(ablage)).isEmpty();
    }

    /** Der offene Auftrag gehört noch zum vorigen Knopfdruck. */
    @Test
    void schnellHintereinanderGedrueckteKnoepfeGehenNichtVerloren() throws Exception {
        lege("a.txt", "a");
        ordneZu("a.txt", "Bank", "a", 2025);
        for (int i = 0; i < 5; i++) {
            sende("POST", "", null, 204);
            sende("DELETE", "", null, 204);
            sende("POST", "", null, 204);
            sende("POST", "", null, 204);
            JsonNode vorschau = warteAufPhase("VORSCHAU");
            assertThat(vorschau.path("offen").asInt()).isOne();
            gibFrei(vorschau);
            sende("POST", "/" + vorschau.path("id").asString() + "/ruecknahme", null, 204);
            sende("POST", "/anhalten", null, 204);
            sende("POST", "/fortsetzen", null, 204);
            warteAufPhase("ZURUECKGENOMMEN");
        }
        assertThat(dateien(bestand)).containsExactly("a.txt", "immer da.txt");
        assertThat(dateien(ablage)).isEmpty();
    }

    @Test
    void eineEinzelneDateiLaesstSichAmDokumentZuruecklegen() throws Exception {
        for (String name : List.of("a", "b")) {
            lege(name + ".txt", name);
            ordneZu(name + ".txt", "Bank", name, 2025);
        }
        Map<String, Zustand> vorher = stand(bestand);
        UUID dokument = dokument("a.txt");
        gibFrei(erstelleVorschau());
        warteAufPhase("FERTIG");
        long nummer = daten.nummer(dokument);
        var weg = einzelheiten(nummer).bewegungen().getFirst();
        assertThat(weg.vonBestand()).isTrue();
        assertThat(weg.ruecknehmbar()).isTrue();

        Zugriff.alsPerson(verwalter, () -> {
            dokumente.legeZurueck(verwalter, nummer, weg.id());
            return null;
        });

        warteBis(() -> assertThat(dateien(bestand)).contains("a.txt"));
        warteBis(() -> assertThat(einzelheiten(nummer).bewegungen().getFirst().nachBestand())
                .isTrue());
        assertThat(stand(bestand).get("a.txt")).isEqualTo(vorher.get("a.txt"));
        warteAufDurchsicht();
        assertThat(zahl("select count(*) from dokument")).isEqualTo(3);
        // Alles zurückzunehmen stört sich daran nicht.
        nimmZurueck();
        assertThat(aktuell().path("zurueckgelegt").asInt()).isEqualTo(2);
        assertThat(stand(bestand)).isEqualTo(vorher);
    }

    @Test
    void nurDerVerwalterDarfDas() throws Exception {
        String durchgang = "/" + UUID.randomUUID();
        for (String[] aufruf : new String[][] {
            {"GET", ""},
            {"GET", "/ordner?nach=NEU"},
            {"GET", "/dateien?nach=NEU&ordner=x"},
            {"GET", durchgang + "/gebliebene"},
            {"POST", ""},
            {"DELETE", ""},
            {"PUT", "/auswahl"},
            {"POST", durchgang + "/freigabe"},
            {"POST", "/anhalten"},
            {"POST", "/fortsetzen"},
            {"POST", durchgang + "/ruecknahme"}
        }) {
            Object inhalt = aufruf[1].endsWith("auswahl")
                    ? Map.of("ordner", "", "nach", "ALT", "ausgenommen", true)
                    : aufruf[1].endsWith("freigabe") ? Map.of("dateien", 1) : null;
            sende(Person.Rolle.NUTZER, aufruf[0], aufruf[1], inhalt, 403);
        }
    }

    /** Mehr als ein Schub, mit allem, was beim Zurücklegen schiefgehen könnte. */
    private void testbestand() throws Exception {
        lege("Rechnung im obersten Ordner.txt", "oben");
        lege("Alt/Konto/Auszug.txt", "Auszug");
        lege("Alt/Konto/auszug.txt", "auszug klein");
        lege("Alt/Konto/ohne Endung", "ohne Endung");
        lege("Alt/Doppelt/Kopie von Auszug.txt", "Auszug");
        lege("Alt/Umlaute äöü/Straße „1“.txt", "Umlaute");
        Files.createDirectories(bestand.resolve("Alt/Leerer Ordner"));
        Files.setPosixFilePermissions(
                bestand.resolve("Alt/Konto/Auszug.txt"), PosixFilePermissions.fromString("rw-r-----"));
        for (int i = 1; i <= 55; i++) {
            lege("Viele/Brief " + i + ".txt", "Brief " + i);
        }
        ordneZu("immer da.txt", "Sonstiges", "Immer da", 2024);
        ordneZu("Rechnung im obersten Ordner.txt", "Energie", "Rechnung", 2024);
        ordneZu("Alt/Konto/Auszug.txt", "Bank", "Auszug", 2025);
        ordneZu("Alt/Konto/auszug.txt", "Bank", "Auszug", 2025);
        ordneZu("Alt/Konto/ohne Endung", "Bank", "Ohne", 2025);
        ordneZu("Alt/Umlaute äöü/Straße „1“.txt", "Auto", "Straße", 2025);
        for (int i = 1; i <= 55; i++) {
            ordneZu("Viele/Brief " + i + ".txt", "Versicherung", "Beitrag", 2020 + i % 5);
        }
    }

    private void lege(String pfad, String inhalt) throws IOException {
        Path datei = bestand.resolve(pfad);
        Files.createDirectories(datei.getParent());
        Files.writeString(datei, inhalt);
        Files.setLastModifiedTime(
                datei,
                FileTime.from(Instant.parse("2019-04-05T06:07:08.123456789Z").plusSeconds(inhalt.length())));
    }

    /** Wartet, bis die Überwachung die Datei gefunden hat. */
    private void ordneZu(String pfad, String kategorie, String titel, int jahr) throws Exception {
        UUID dokument = dokument(pfad);
        dienst(() -> transaktion.execute(status -> {
            UUID id = jdbc.sql("select id from kategorie where name = ?")
                    .param(kategorie)
                    .query(UUID.class)
                    .single();
            zuordnungen.ordneZu(
                    dokument,
                    new Vorschlag(
                            null,
                            "Musterbank",
                            LocalDate.of(jahr, 3, 1),
                            null,
                            titel,
                            new Ziel(null, id),
                            List.of(),
                            false,
                            false,
                            List.of()));
            return true;
        }));
    }

    private Einzelheiten einzelheiten(long nummer) {
        return Zugriff.alsPerson(verwalter, () -> dokumente.einzelheiten(verwalter, nummer));
    }

    private UUID dokument(String pfad) throws Exception {
        warteBis(() -> assertThat(dienst(() -> jdbc.sql("select count(*) from datei where pfad = ?")
                        .param(pfad)
                        .query(Integer.class)
                        .single()))
                .as(pfad)
                .isOne());
        return dienst(() -> jdbc.sql("select dokument_id from datei where pfad = ?")
                .param(pfad)
                .query(UUID.class)
                .single());
    }

    private void brichAb(Abbruch abbruch, boolean zurueck, String von, String nach) throws IOException {
        dienst(() -> jdbc.sql("""
                        insert into dateibewegung (datei_id, von_pfad, nach_pfad, sha256, von_quelle_id, nach_quelle_id)
                        select f.id, f.pfad, :nach, f.sha256, f.quelle_id,
                               case when :zurueck then (select id from quelle where art = 'bestand') end
                          from datei f where f.pfad = :von
                        """)
                .param("nach", nach)
                .param("zurueck", zurueck)
                .param("von", von)
                .update());
        Files.writeString(
                bestand.resolve(".wuehlmaus-bestand"),
                dienst(() -> jdbc.sql("select id from quelle where art = 'bestand'")
                        .query(String.class)
                        .single()));
        Path quelle = (zurueck ? ablage : bestand).resolve(von);
        Path ziel = (zurueck ? bestand : ablage).resolve(nach);
        Files.createDirectories(ziel.getParent());
        switch (abbruch) {
            case VOR_DER_KOPIE -> {}
            case LEERER_PLATZHALTER -> Files.createFile(ziel);
            case KOPIE_NEBEN_DEM_ORIGINAL -> Files.copy(quelle, ziel, StandardCopyOption.COPY_ATTRIBUTES);
            case VOR_DEM_ABSCHLUSS -> Files.move(quelle, ziel);
        }
    }

    private void fuehreEinenSchubAus() throws Exception {
        UUID durchgang = UUID.fromString(aktuell().path("id").asString());
        Zugriff.alsDienst(() -> {
            var abschluss = lauf.fuehreAus(new Auftrag(
                    UUID.randomUUID(), Umsortierungslauf.NAME, Map.of("durchgang", durchgang.toString()), 1));
            transaktion.executeWithoutResult(status -> abschluss.speichere());
            return true;
        });
    }

    private JsonNode erstelleVorschau() throws Exception {
        sende("POST", "", null, 204);
        return warteAufPhase("VORSCHAU");
    }

    private void gibFrei(JsonNode vorschau) throws Exception {
        sende(
                "POST",
                "/" + vorschau.path("id").asString() + "/freigabe",
                Map.of("dateien", vorschau.path("offen").asInt()),
                204);
    }

    private void nimmZurueck() throws Exception {
        sende("POST", "/" + aktuell().path("id").asString() + "/ruecknahme", null, 204);
        warteAufPhase("ZURUECKGENOMMEN");
    }

    private JsonNode warteAufPhase(String phase) throws Exception {
        warteBis(() -> assertThat(aktuell().path("phase").asString())
                .as(aktuell().toString())
                .isEqualTo(phase));
        return aktuell();
    }

    private JsonNode lage() throws Exception {
        return json.readTree(sende("GET", "", null, 200));
    }

    private JsonNode aktuell() throws Exception {
        return lage().path("aktuell");
    }

    private Map<String, Integer> ordner(String nach) throws Exception {
        Map<String, Integer> ergebnis = new TreeMap<>();
        json.readTree(sende("GET", "/ordner?nach=" + nach, null, 200))
                .path("ordner")
                .forEach(gruppe -> ergebnis.put(
                        gruppe.path("ordner").asString(), gruppe.path("dateien").asInt()));
        return ergebnis;
    }

    private Map<String, Integer> ordnerNachNeuerVorschau() throws Exception {
        bestandsueberwachung.start();
        erstelleVorschau();
        return ordner("NEU");
    }

    private JsonNode liste(String nach, String ordner) throws Exception {
        return json.readTree(sende("GET", "/dateien?nach=" + nach + "&ordner=" + ordner, null, 200))
                .path("dateien");
    }

    /** Alle Dateien der Vorschau, alter und neuer Pfad. */
    private Map<String, String> wege(JsonNode vorschau) throws Exception {
        Map<String, String> ergebnis = new TreeMap<>();
        for (String ordner : ordner("ALT").keySet()) {
            for (int seite = 0; seite < 2; seite++) {
                json.readTree(sende("GET", "/dateien?nach=ALT&ordner=" + ordner + "&seite=" + seite, null, 200))
                        .path("dateien")
                        .forEach(datei -> ergebnis.put(
                                datei.path("von").asString(), datei.path("nach").asString()));
            }
        }
        assertThat(ergebnis).hasSize(vorschau.path("offen").asInt());
        return ergebnis;
    }

    private Map<String, String> gebliebene(JsonNode durchgang) throws Exception {
        Map<String, String> ergebnis = new TreeMap<>();
        json.readTree(sende("GET", "/" + durchgang.path("id").asString() + "/gebliebene", null, 200))
                .path("dateien")
                .forEach(datei -> ergebnis.put(
                        datei.path("von").asString(), datei.path("grund").asString()));
        return ergebnis;
    }

    private String sende(String methode, String adresse, @Nullable Object inhalt, int status) throws Exception {
        return sende(Person.Rolle.VERWALTER, methode, adresse, inhalt, status);
    }

    private String sende(Person.Rolle rolle, String methode, String adresse, @Nullable Object inhalt, int status)
            throws Exception {
        MockHttpServletResponse antwort = mockMvc.perform(request(HttpMethod.valueOf(methode), ADRESSE + adresse)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(inhalt == null ? "" : json.writeValueAsString(inhalt))
                        .with(angemeldet(verwalter, rolle))
                        .with(csrf()))
                .andReturn()
                .getResponse();
        String text = antwort.getContentAsString(StandardCharsets.UTF_8);
        assertThat(antwort.getStatus()).as(methode + " " + adresse + " " + text).isEqualTo(status);
        return text;
    }

    private String lies(UUID dokument) throws Exception {
        return Zugriff.alsPerson(verwalter, () -> {
            var original = originale.zu(dokument).getFirst();
            try (var inhalt = originale.oeffne(original)) {
                return new String(inhalt.readAllBytes(), StandardCharsets.UTF_8);
            }
        });
    }

    /** Mindestens eine laufende und eine nächtliche. Nur diese sucht, was verschwunden ist. */
    private void warteAufDurchsicht() throws Exception {
        Thread.sleep(700);
        Zugriff.alsDienst(() -> {
            var abschluss = durchsicht.fuehreAus(new Auftrag(UUID.randomUUID(), Durchsicht.NAME, Map.of(), 1));
            transaktion.executeWithoutResult(status -> abschluss.speichere());
            return true;
        });
    }

    private List<UUID> alleDokumente() {
        return dienst(() -> jdbc.sql("select id from dokument order by id")
                .query(UUID.class)
                .list());
    }

    private int zahl(String abfrage) {
        return dienst(() -> jdbc.sql(abfrage).query(Integer.class).single());
    }

    private static int anzahlImBestand() {
        return dateien(bestand).size();
    }

    /** Die Pfade aller Dateien, in der Ablage ohne die eigenen der Wühlmaus. */
    private static List<String> dateien(Path wurzel) {
        List<String> ergebnis = new ArrayList<>();
        stand(wurzel).forEach((pfad, zustand) -> {
            if (zustand.inhalt() != null && !(wurzel.equals(ablage) && pfad.startsWith(".wuehlmaus"))) {
                ergebnis.add(pfad);
            }
        });
        return ergebnis;
    }

    private static Map<String, Zustand> stand(Path wurzel) {
        Map<String, Zustand> ergebnis = new TreeMap<>();
        try (Stream<Path> alles = Files.walk(wurzel)) {
            for (Path pfad : alles.toList()) {
                String rechte = PosixFilePermissions.toString(Files.getPosixFilePermissions(pfad));
                ergebnis.put(
                        wurzel.relativize(pfad).toString(),
                        Files.isDirectory(pfad)
                                ? new Zustand(rechte, null, null)
                                : new Zustand(rechte, Files.readString(pfad), Files.getLastModifiedTime(pfad)));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return ergebnis;
    }

    private static void leere(Path ordner) throws IOException {
        try (Stream<Path> alles = Files.walk(ordner)) {
            for (Path pfad : alles.sorted(Comparator.reverseOrder()).toList()) {
                if (!pfad.equals(ordner)) {
                    Files.delete(pfad);
                }
            }
        }
    }

    private static <T> T dienst(Supplier<T> arbeit) {
        return Zugriff.alsDienst(arbeit::get);
    }
}
