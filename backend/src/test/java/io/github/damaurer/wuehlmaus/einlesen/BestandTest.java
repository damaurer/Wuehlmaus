package io.github.damaurer.wuehlmaus.einlesen;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart.Abschluss;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/** Die laufende Überwachung gegen einen echten Ordner. Jeder Test hat darin seinen eigenen Unterordner. */
@SpringBootTest(
        properties = {
            "wuehlmaus.bestand.takt=100ms",
            "wuehlmaus.bestand.durchsicht=500ms",
            "wuehlmaus.bestand.ruhe=700ms",
            "wuehlmaus.auftraege.nachfrage=50ms"
        })
@Import(Datenbankcontainer.class)
class BestandTest {

    @TempDir
    private static Path bestand;

    @DynamicPropertySource
    static void ordner(DynamicPropertyRegistry angaben) {
        angaben.add("wuehlmaus.bestand.ordner", bestand::toString);
    }

    /** Damit der Bestand nie leer ist und deshalb als nicht erreichbar gilt. */
    @BeforeAll
    static void legeEtwasHinein() throws IOException {
        Files.writeString(bestand.resolve("immer da.txt"), "immer da");
    }

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private TransactionTemplate transaktion;

    @Autowired
    private Durchsicht durchsicht;

    @Autowired
    private Bestandsueberwachung ueberwachung;

    @Autowired
    private Dokumente dokumente;

    private UUID verwalter;
    private String name;
    private Path ordner;

    @BeforeEach
    void beginne() throws IOException {
        verwalter = Zugriff.alsDienst(() -> {
            jdbc.sql("""
                            insert into person (anmeldename, name, passwort_hash, rolle)
                            values ('erika', 'Erika', 'hash', 'verwalter') on conflict do nothing
                            """).update();
            return jdbc.sql("select id from person where anmeldename = 'erika'")
                    .query(UUID.class)
                    .single();
        });
        name = "Test-" + UUID.randomUUID();
        ordner = Files.createDirectory(bestand.resolve(name));
    }

    @Test
    void erfasstDenGanzenOrdnerUndAendertDarinNichts() throws Exception {
        schreibe("Steuer/2025/Bescheid für Erika.pdf", "%PDF-1.7 Bescheid %%EOF");
        schreibe("Energie/Rechnung.docx", "Rechnung");
        schreibe("ohne Endung", "ohne");
        schreibe("Energie/.DS_Store", "System");
        schreibe("Energie/leer.pdf", "");
        Map<String, String> vorher = stand();

        warteBis(() -> assertThat(dateien()).hasSize(3));

        assertThat(dateien())
                .containsKeys("Steuer/2025/Bescheid für Erika.pdf", "Energie/Rechnung.docx", "ohne Endung");
        assertThat(wert("select mime from datei where pfad = ?", "Steuer/2025/Bescheid für Erika.pdf"))
                .isEqualTo("application/pdf");
        assertThat(wert(
                        "select d.titel from dokument d join herkunft h on h.dokument_id = d.id"
                                + " where h.externer_schluessel = ?",
                        "Steuer/2025/Bescheid für Erika.pdf"))
                .isEqualTo("Bescheid für Erika");
        assertThat(stand()).isEqualTo(vorher);
        assertThat(ueberwachung.hinweis()).isEmpty();
    }

    @Test
    void altbestandIstNurWasDieErsteDurchsichtFindet() throws Exception {
        warteBis(() -> assertThat(altbestand("immer da.txt")).containsExactly(true));
        warteBis(() -> assertThat(
                        Zugriff.alsDienst(() -> jdbc.sql("select count(erfasst_am) from quelle where art = 'bestand'")
                                .query(Long.class)
                                .single()))
                .isEqualTo(1));
        schreibe("neu.txt", "neu " + name);

        warteBis(() -> assertThat(altbestand(name + "/neu.txt")).containsExactly(false));
        assertThat(Zugriff.alsDienst(() -> jdbc.sql("""
                        select vorrang from auftrag where art = 'text_gewinnen' and angaben ->> 'dokument' = ?
                        """)
                        .param(dateien().get("neu.txt").toString())
                        .query(Integer.class)
                        .list()))
                .containsExactly(300);
    }

    @Test
    void bisZurZuordnungSiehtEsNurDerVerwalter() throws Exception {
        schreibe("a.txt", "nur für Erika " + name);
        warteBis(() -> assertThat(dateien()).hasSize(1));
        UUID dokument = dateien().get("a.txt");
        UUID andere = Zugriff.alsDienst(() -> jdbc.sql("""
                        insert into person (anmeldename, name, passwort_hash, rolle)
                        values (gen_random_uuid()::text, 'Max', 'hash', 'nutzer') returning id
                        """).query(UUID.class).single());

        assertThat(sichtbare(verwalter)).contains(dokument);
        assertThat(sichtbare(andere)).doesNotContain(dokument);
    }

    @Test
    void gleicherInhaltIstDasselbeDokument() throws Exception {
        for (int i = 0; i < 10; i++) {
            schreibe("Kopie " + i + ".txt", "gleich " + name);
        }

        warteBis(() -> assertThat(dateien()).hasSize(10));

        assertThat(dateien().values()).containsOnly(dateien().get("Kopie 0.txt"));
        assertThat(anzahl("select count(*) from herkunft where externer_schluessel like ?"))
                .isEqualTo(10);
    }

    @Test
    void wartetBisEineDateiVollstaendigIst() throws Exception {
        Path datei = schreibe("langsam.txt", "Anfang " + name);
        for (int i = 0; i < 15; i++) {
            Thread.sleep(200);
            Files.writeString(datei, " Teil " + i, StandardOpenOption.APPEND);
            assertThat(dateien()).isEmpty();
        }

        warteBis(() -> assertThat(dateien()).hasSize(1));

        assertThat(anzahl("select groesse from datei where pfad like ?")).isEqualTo(Files.size(datei));
    }

    @Test
    void einGeaenderterInhaltBleibtDasselbeDokument() throws Exception {
        schreibe("Brief.txt", "erste Fassung " + name);
        warteBis(() -> assertThat(dateien()).hasSize(1));
        UUID dokument = dateien().get("Brief.txt");
        String vorher = pruefsumme("Brief.txt");

        schreibe("Brief.txt", "zweite Fassung " + name);

        warteBis(() -> assertThat(pruefsumme("Brief.txt")).isNotEqualTo(vorher));
        assertThat(dateien()).containsExactly(Map.entry("Brief.txt", dokument));
    }

    @Test
    void aendertSichEineVonZweiKopienWirdSieEinEigenesDokument() throws Exception {
        schreibe("a.txt", "gleich " + name);
        schreibe("b.txt", "gleich " + name);
        warteBis(() -> assertThat(dateien()).hasSize(2));
        UUID dokument = dateien().get("a.txt");

        schreibe("b.txt", "nicht mehr gleich " + name);

        warteBis(() -> assertThat(dateien().get("b.txt")).isNotEqualTo(dokument));
        assertThat(dateien()).containsEntry("a.txt", dokument);
    }

    @Test
    void nachDemVerschiebenBleibtEsDasselbeDokumentUndDerAlteOrtGiltNachtsAlsVermisst() throws Exception {
        schreibe("alt/Brief.txt", "Brief " + name);
        warteBis(() -> assertThat(dateien()).hasSize(1));
        UUID dokument = dateien().get("alt/Brief.txt");

        Files.move(ordner.resolve("alt"), ordner.resolve("neu"));
        warteBis(() -> assertThat(dateien()).containsEntry("neu/Brief.txt", dokument));
        gleicheAb();
        assertThat(vermisste()).containsExactly(name + "/alt/Brief.txt");

        Files.move(ordner.resolve("neu"), ordner.resolve("alt"));
        warteBis(() -> assertThat(vermisste()).isEmpty());
        gleicheAb();
        assertThat(vermisste()).containsExactly(name + "/neu/Brief.txt");
        assertThat(dateien().values()).containsOnly(dokument);
    }

    @Test
    void verschwindetEineDateiVorDerAufnahmeWirdSieSpaeterTrotzdemGefunden() throws Exception {
        Path datei = schreibe("fluechtig.txt", "da und weg " + name);
        warteBis(() -> assertThat(anzahl("select count(*) from fund where pfad like ?"))
                .isEqualTo(1));
        Path anderswo = bestand.resolveSibling(name);
        FileTime zeit = Files.getLastModifiedTime(datei);
        Files.move(datei, anderswo);
        warteBis(() -> assertThat(anzahl("select count(*) from fund where pfad like ?"))
                .isZero());
        assertThat(dateien()).isEmpty();

        Files.move(anderswo, datei);
        Files.setLastModifiedTime(datei, zeit);

        warteBis(() -> assertThat(dateien()).hasSize(1));
    }

    @Test
    void derNaechtlicheAbgleichVersuchtGescheiterteNochmal() throws Exception {
        UUID auftrag = Zugriff.alsDienst(() -> jdbc.sql("""
                        insert into auftrag (art, vorrang, braucht_llm, zustand, versuche, fruehestens_am, beendet_am,
                                             angaben)
                        values ('datei_aufnehmen', 100, false, 'gescheitert', 5, now(), now(),
                                jsonb_build_object('fund', gen_random_uuid())) returning id
                        """).query(UUID.class).single());

        gleicheAb();

        warteBis(() -> assertThat(Zugriff.alsDienst(() -> jdbc.sql("select zustand from auftrag where id = ?")
                        .param(auftrag)
                        .query(String.class)
                        .single()))
                .isEqualTo("fertig"));
    }

    private void gleicheAb() throws Exception {
        Zugriff.alsDienst(() -> {
            Abschluss abschluss = durchsicht.fuehreAus(new Auftrag(UUID.randomUUID(), Durchsicht.NAME, Map.of(), 1));
            transaktion.executeWithoutResult(status -> abschluss.speichere());
            return null;
        });
    }

    private Path schreibe(String pfad, String inhalt) throws IOException {
        Path datei = ordner.resolve(pfad);
        Files.createDirectories(datei.getParent());
        return Files.writeString(datei, inhalt);
    }

    /** Pfade im eigenen Unterordner und das Dokument dazu. */
    private Map<String, UUID> dateien() {
        Map<String, UUID> ergebnis = new TreeMap<>();
        Zugriff.alsDienst(() -> {
            jdbc.sql("select pfad, dokument_id from datei where pfad like ?")
                    .param(name + "/%")
                    .query(satz -> {
                        ergebnis.put(
                                satz.getString("pfad").substring(name.length() + 1),
                                satz.getObject("dokument_id", UUID.class));
                    });
            return null;
        });
        return ergebnis;
    }

    private List<Boolean> altbestand(String pfad) {
        return Zugriff.alsDienst(() -> jdbc.sql(
                        "select d.altbestand from dokument d join datei f on f.dokument_id = d.id where f.pfad = ?")
                .param(pfad)
                .query(Boolean.class)
                .list());
    }

    private List<String> vermisste() {
        return Zugriff.alsDienst(
                () -> jdbc.sql("select pfad from datei where pfad like ? and vermisst_seit is not null order by pfad")
                        .param(name + "/%")
                        .query(String.class)
                        .list());
    }

    private List<UUID> sichtbare(UUID person) {
        return Zugriff.alsPerson(
                person,
                () -> dokumente.liste(person, Vorfilter.ALLE, null, null, 0).dokumente().stream()
                        .map(Dokumente.Dokument::id)
                        .toList());
    }

    private String pruefsumme(String pfad) {
        return wert("select encode(sha256, 'hex') from datei where pfad = ?", pfad);
    }

    private String wert(String abfrage, String pfad) {
        return Zugriff.alsDienst(() ->
                jdbc.sql(abfrage).param(name + "/" + pfad).query(String.class).single());
    }

    private long anzahl(String abfrage) {
        return Zugriff.alsDienst(
                () -> jdbc.sql(abfrage).param(name + "/%").query(Long.class).single());
    }

    /** Name, Größe, Zeitpunkt und Inhalt von allem im eigenen Unterordner. */
    private Map<String, String> stand() throws IOException {
        Map<String, String> ergebnis = new TreeMap<>();
        try (Stream<Path> alles = Files.walk(ordner)) {
            for (Path pfad : alles.toList()) {
                ergebnis.put(
                        pfad.toString(),
                        Files.getLastModifiedTime(pfad) + (Files.isRegularFile(pfad) ? Files.readString(pfad) : ""));
            }
        }
        return ergebnis;
    }

    @FunctionalInterface
    interface Pruefung {
        void pruefe() throws Exception;
    }

    static void warteBis(Pruefung pruefung) throws Exception {
        long ende = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (true) {
            try {
                pruefung.pruefe();
                return;
            } catch (AssertionError e) {
                if (System.nanoTime() > ende) {
                    throw e;
                }
                Thread.sleep(50);
            }
        }
    }
}
