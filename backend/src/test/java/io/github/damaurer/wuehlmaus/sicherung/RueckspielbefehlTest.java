package io.github.damaurer.wuehlmaus.sicherung;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.ablage.Pruefsumme;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.personen.Befehlsaufruf;
import io.github.damaurer.wuehlmaus.sicherung.Sicherungsspeicher.Verzeichnis;
import io.github.damaurer.wuehlmaus.zugaenge.Geheimnis;
import io.github.damaurer.wuehlmaus.zugaenge.Zugaenge;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.FileSystemUtils;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

/** Die Anwendung ist das alte Gerät. Das neue hat einen eigenen Datenbankserver, auf dem es noch nichts gibt. */
@SpringBootTest(
        properties = {"wuehlmaus.auftraege.nachfrage=50ms", "wuehlmaus.eingang.takt=1h", "wuehlmaus.versand.takt=1h"})
@Import(Datenbankcontainer.class)
class RueckspielbefehlTest {

    private static final String ALTER_SCHLUESSEL = "1:" + Base64.getEncoder().encodeToString(new byte[32]);
    private static final String ANDERER_SCHLUESSEL =
            "2:" + Base64.getEncoder().encodeToString("x".repeat(32).getBytes());

    @TempDir
    private static Path altesGeraet;

    private static PostgreSQLContainer neueDatenbank;
    /** Entsteht einmal für alle Tests. */
    private static Instant gesichertUm;

    private static UUID beschraenktes;
    private static UUID berechtigt;
    private static UUID andere;

    @TempDir
    private Path neuesGeraet;

    @DynamicPropertySource
    static void ordner(DynamicPropertyRegistry angaben) throws IOException {
        Path schluessel = altesGeraet.resolve("hauptschluessel");
        Files.writeString(schluessel, ALTER_SCHLUESSEL);
        Files.createDirectories(altesGeraet.resolve("ablage"));
        Files.createDirectories(altesGeraet.resolve("ziel"));
        angaben.add("wuehlmaus.hauptschluessel", schluessel::toString);
        angaben.add("wuehlmaus.ablage", () -> altesGeraet.resolve("ablage").toString());
        angaben.add(
                "wuehlmaus.sicherung.ordner", () -> altesGeraet.resolve("ziel").toString());
    }

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper json;

    @Autowired
    private Sicherungsziel ziel;

    @Autowired
    private Sicherungslauf lauf;

    @Autowired
    private Zugaenge zugaenge;

    @Autowired
    private PostgreSQLContainer alteDatenbank;

    @BeforeAll
    static void starteNeueDatenbank() throws IOException {
        neueDatenbank = Datenbankcontainer.neu();
        neueDatenbank.start();
    }

    @AfterAll
    static void beende() {
        neueDatenbank.stop();
        gesichertUm = null;
    }

    @BeforeEach
    void leeresNeuesGeraet() throws Exception {
        if (gesichertUm == null) {
            sichereAltesGeraet();
        }
        JdbcClient server = neu("postgres");
        for (String name : List.of("wuehlmaus", "wuehlmaus_zurueck", "wuehlmaus_vorher")) {
            server.sql("drop database if exists " + name + " with (force)").update();
        }
        server.sql("drop role if exists wm_person").update();
        server.sql("drop role if exists wm_dienst").update();
        server.sql("create database wuehlmaus").update();

        Files.createDirectories(neuesGeraet.resolve("ablage"));
        FileSystemUtils.copyRecursively(altesGeraet.resolve("ziel"), neuesGeraet.resolve("ziel"));
        Files.writeString(neuesGeraet.resolve("hauptschluessel"), ALTER_SCHLUESSEL);
    }

    @Test
    void einLeeresSystemStehtDanachWiederDa() throws Exception {
        // Auch wenn der Schlüssel inzwischen gewechselt hat.
        Files.writeString(neuesGeraet.resolve("hauptschluessel"), ALTER_SCHLUESSEL + "\n" + ANDERER_SCHLUESSEL);

        Befehlsaufruf ergebnis = spieleZurueck("1\n");

        assertThat(ergebnis.status()).as(ergebnis.ausgabe()).isZero();
        assertThat(ergebnis.ausgabe())
                .contains("Dokumente:  2", "Dateien:    4 mit richtiger Prüfsumme", "so viele Zeilen wie beim Sichern")
                .doesNotContain("fehlten", "beschädigt", "nur-ein-Geheimnis");
        JdbcClient neue = neu("wuehlmaus");
        for (String tabelle : List.of(
                "person",
                "gruppe",
                "ordner",
                "dokument",
                "dokument_sichtbar",
                "zugriff",
                "datei",
                "zugang",
                "protokoll",
                "einstellung",
                "ablage")) {
            String abfrage =
                    "select md5(coalesce(string_agg(t::text, '' order by t::text), '')) from %s t".formatted(tabelle);
            assertThat(neue.sql(abfrage).query(String.class).single())
                    .as(tabelle)
                    .isEqualTo(Zugriff.alsDienst(
                            () -> jdbc.sql(abfrage).query(String.class).single()));
        }
        // Ohne das Kennzeichen hielte das Backend die Ablage für nicht eingehängt.
        for (String pfad : List.of(
                ".wuehlmaus-ablage",
                "Archiv/Erika/Bescheid.pdf",
                "Archiv/Erika/Kopie.pdf",
                "Beschränkt/Groß.bin",
                "Eingang/Scan.pdf")) {
            assertThat(neuesGeraet.resolve("ablage").resolve(pfad))
                    .hasSameBinaryContentAs(altesGeraet.resolve("ablage").resolve(pfad));
        }
        assertThat(neue.sql("select zustand from sendung where nachsehen_am is not null")
                        .query(String.class)
                        .list())
                .containsExactly("unklar");
        assertThat(sieht(berechtigt)).isTrue();
        assertThat(sieht(andere)).isFalse();
        // Die Sicherung von heute soll nicht gleich nach dem Start von einer neuen ersetzt werden.
        assertThat(neue.sql("""
                                select count(*) from auftrag
                                 where art = 'sicherung_erstellen' and einmalig is not null and zustand = 'fertig'
                                """).query(Long.class).single()).isPositive();
        assertThat(neue.sql("select count(*) from auftrag where art = 'sicherung_erstellen' and beendet_am is null")
                        .query(Long.class)
                        .single())
                .isZero();
        assertThat(neue.sql("select beendet_am from sicherung where gelungen and dateien = 4")
                        .query(OffsetDateTime.class)
                        .single()
                        .toInstant())
                .isEqualTo(gesichertUm);
        assertThat(datenbanken()).containsExactly("postgres", "wuehlmaus");

        // Jetzt gibt es Konten, und ein zweiter Aufruf fasst nichts mehr an.
        neue.sql("update dokument set titel = 'inzwischen geändert'").update();
        Befehlsaufruf zweiter = spieleZurueck("1\n");
        assertThat(zweiter.status()).isEqualTo(1);
        assertThat(zweiter.ausgabe()).contains("schon eingerichtet");
        assertThat(neue.sql("select distinct titel from dokument")
                        .query(String.class)
                        .list())
                .containsExactly("inzwischen geändert");
    }

    @Test
    void wasBeschaedigtIstFaelltAufUndEinNeuerVersuchGeht() throws Exception {
        Sicherungsspeicher speicher = speicher(neuesGeraet.resolve("ziel"));
        Path datenbank = finde(".datenbank");
        byte[] heil = Files.readAllBytes(datenbank);
        byte[] halb = Arrays.copyOf(heil, heil.length / 2);
        Files.write(datenbank, halb);
        assertThat(spieleZurueck("1\n"))
                .satisfies(ergebnis -> assertThat(ergebnis.status()).isEqualTo(1))
                .satisfies(ergebnis -> assertThat(ergebnis.ausgabe()).contains("beschädigt", "nichts zurückgespielt"));
        assertThat(neu("wuehlmaus")
                        .sql("select count(*) from person")
                        .query(Long.class)
                        .single())
                .isZero();
        Files.write(datenbank, heil);

        Verzeichnis echtes = speicher.liesVerzeichnis(gesichertUm);
        Map<String, Long> andereZahl = new HashMap<>(echtes.zeilen());
        andereZahl.merge("dokument", 1L, Long::sum);
        ersetze(speicher, echtes, andereZahl);
        assertThat(spieleZurueck("1\n").ausgabe()).contains("fehlen Zeilen oder sind zu viele: dokument.");
        ersetze(speicher, echtes, null); // wie in Sicherungen, die vor dieser Prüfung entstanden sind

        // Eine einzelne beschädigte Datei soll nicht verhindern, dass alles andere zurückkommt.
        String name = speicher.name(new Pruefsumme(sha256("Bescheid")));
        Files.write(finde(name), new byte[] {1, 2, 3});
        Befehlsaufruf ergebnis = spieleZurueck("1\n");
        assertThat(ergebnis.status()).isEqualTo(1);
        assertThat(ergebnis.ausgabe())
                .contains("Dateien:    2 mit richtiger Prüfsumme", "älteren Sicherung")
                .contains("In der Sicherung beschädigt", "Archiv/Erika/Bescheid.pdf", "Archiv/Erika/Kopie.pdf");
        assertThat(neuesGeraet.resolve("ablage/Archiv/Erika/Bescheid.pdf")).doesNotExist();
        assertThat(neuesGeraet.resolve("ablage/Eingang/Scan.pdf")).exists();
        assertThat(sieht(berechtigt)).isTrue();
    }

    @Test
    void ohnePassendenSchluesselOderSicherungAendertSichNichts() throws Exception {
        Path schluessel = neuesGeraet.resolve("hauptschluessel");
        assertThat(scheitert("\n")).contains("Es ist nichts geändert.");
        Files.writeString(schluessel, ANDERER_SCHLUESSEL);
        assertThat(scheitert("1\n")).contains("Keine der Sicherungen lässt sich mit diesem Hauptschlüssel lesen");
        Files.delete(schluessel);
        assertThat(scheitert("1\n")).contains("Der Hauptschlüssel fehlt oder ist unbrauchbar");
        Files.writeString(schluessel, ALTER_SCHLUESSEL);
        FileSystemUtils.deleteRecursively(neuesGeraet.resolve("ziel"));
        Files.createDirectories(neuesGeraet.resolve("ziel"));
        assertThat(scheitert("1\n")).contains("liegt keine");
        assertThat(neu("wuehlmaus")
                        .sql("select to_regclass('public.person') is null")
                        .query(Boolean.class)
                        .single())
                .isTrue();
    }

    @Test
    void laeuftDasBackendNochSagtErEs() throws Exception {
        neu("postgres")
                .sql("create role wm_dienst login superuser password 'nur-im-Test'")
                .update();
        try (var verbindung = DriverManager.getConnection(neueDatenbank.getJdbcUrl(), "wm_dienst", "nur-im-Test")) {
            assertThat(verbindung.isValid(5)).isTrue();
            assertThat(scheitert("1\n")).contains("Das Backend läuft noch");
        }
    }

    @Test
    void vorhandeneDateienBleibenWieSieSind() throws Exception {
        Path bescheid = neuesGeraet.resolve("ablage/Archiv/Erika/Bescheid.pdf");
        Files.createDirectories(bescheid.getParent());
        Files.writeString(bescheid, "etwas anderes");
        Path kennzeichen = neuesGeraet.resolve("ablage/.wuehlmaus-ablage");
        Files.writeString(kennzeichen, UUID.randomUUID() + "\n");
        assertThat(scheitert("1\n")).contains("Dateien einer anderen Installation");

        Files.delete(kennzeichen);
        assertThat(scheitert("1\n")).contains("Archiv/Erika/Bescheid.pdf", "überschreibt nichts");
        assertThat(bescheid).hasContent("etwas anderes");
        assertThat(neuesGeraet.resolve("ablage/Eingang/Scan.pdf")).doesNotExist();

        // Hat die Ablage den Ausfall überstanden, passt sie. Hier fehlt darin nur ein Teil.
        Files.writeString(bescheid, "Bescheid");
        var zeitpunkt = Files.getLastModifiedTime(bescheid);
        Befehlsaufruf ergebnis = spieleZurueck("1\n");
        assertThat(ergebnis.status()).as(ergebnis.ausgabe()).isZero();
        assertThat(ergebnis.ausgabe()).contains("Dateien:    4 mit richtiger Prüfsumme");
        assertThat(Files.getLastModifiedTime(bescheid)).isEqualTo(zeitpunkt);
    }

    @Test
    void andereRechteFallenAuf() throws Exception {
        assertThat(spieleZurueck("1\n").status()).isZero();
        JdbcClient geprueft = neu("wuehlmaus");
        JdbcClient vorbild = JdbcClient.create(new DriverManagerDataSource(
                alteDatenbank.getJdbcUrl(), alteDatenbank.getUsername(), alteDatenbank.getPassword()));
        assertThat(Rechtevergleich.abweichungen(vorbild, geprueft)).isEmpty();
        for (String befehl : List.of(
                "alter table dokument disable row level security",
                "drop policy sichtbar on datei",
                "grant select on zugang to wm_person",
                "alter view vorbild reset (security_invoker)",
                "alter function einlesestand() security invoker",
                "create table fremd (id int)")) {
            geprueft.sql(befehl).update();
        }
        assertThat(Rechtevergleich.abweichungen(vorbild, geprueft))
                .containsExactly("datei", "dokument", "einlesestand()", "vorbild", "zugang");
    }

    private void sichereAltesGeraet() throws Exception {
        await().untilAsserted(() ->
                assertThat(altesGeraet.resolve("ablage/.wuehlmaus-ablage")).exists());
        var daten = new Testdokumente(jdbc);
        berechtigt = daten.person("Erika");
        andere = daten.person("Max");
        lege(daten.dokument(daten.ordner(null), berechtigt), "Archiv/Erika/Bescheid.pdf", "Bescheid");
        beschraenktes = daten.dokument(daten.ordner(null), null);
        daten.beschraenkeDokument(beschraenktes, berechtigt);
        lege(beschraenktes, "Beschränkt/Groß.bin", "x".repeat(200_000));
        UUID erstes = Zugriff.alsDienst(() -> jdbc.sql("select dokument_id from datei where pfad like 'Archiv%'")
                .query(UUID.class)
                .single());
        lege(erstes, "Archiv/Erika/Kopie.pdf", "Bescheid");
        Path scan = altesGeraet.resolve("ablage/Eingang/Scan.pdf");
        Files.createDirectories(scan.getParent());
        Files.writeString(scan, "noch nicht aufgenommen");
        UUID kennung = UUID.randomUUID();
        Zugriff.alsDienst(() -> {
            zugaenge.speichere(new Geheimnis("nur-ein-Geheimnis"));
            // Die Sicherung läuft gerade, so steht es immer in ihr selbst.
            return jdbc.sql("insert into auftrag (art, vorrang, braucht_llm, fruehestens_am)"
                            + " values ('sicherung_erstellen', 1, false, now() + interval '1 hour')")
                    .update();
        });
        bestaetigteEmail();
        ziel.richteEin(kennung, Duration.ofSeconds(5));
        Zugriff.alsDienst(() -> {
            try {
                return lauf.sichere(kennung);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        gesichertUm = speicher(altesGeraet.resolve("ziel")).zeiten().getFirst();
    }

    /** Sie wartet, während die Sicherung entsteht, und geht gleich danach hinaus. */
    private void bestaetigteEmail() {
        JdbcClient.create(new DriverManagerDataSource(
                        alteDatenbank.getJdbcUrl(), alteDatenbank.getUsername(), alteDatenbank.getPassword()))
                .sql("""
                        with q as (insert into quelle (art, name, besitz, person_id)
                                     values ('postfach', 'erika@example.org', 'person', ?) returning id, person_id),
                             p as (insert into postfach (id, rechner, port, verschluesselung, benutzer, nur_fuer_mich)
                                     select id, 'x', 993, 'tls', 'x', true from q returning id),
                             k as (insert into versandkarte (person_id, postfach_id, empfaenger, betreff, text)
                                     select q.person_id, p.id, 'x@example.org', 'x', 'x' from p, q returning id, person_id)
                        insert into sendung (id, karte_id, person_id, pruefwert, nachricht_id)
                        select gen_random_uuid(), id, person_id, 'x', gen_random_uuid()::text from k
                        """)
                .param(berechtigt)
                .update();
    }

    private void lege(UUID dokument, String pfad, String inhalt) throws IOException {
        Path datei = altesGeraet.resolve("ablage").resolve(pfad);
        Files.createDirectories(datei.getParent());
        Files.writeString(datei, inhalt);
        String sha256 = sha256(inhalt);
        long groesse = Files.size(datei);
        Zugriff.alsDienst(
                () -> jdbc.sql("""
                        insert into datei (dokument_id, ablage_id, pfad, sha256, groesse, mime)
                        select ?, id, ?, decode(?, 'hex'), ?, 'text/plain' from ablage
                        """).params(dokument, pfad, sha256, groesse).update());
    }

    private String scheitert(String eingabe) throws Exception {
        Befehlsaufruf ergebnis = spieleZurueck(eingabe);
        assertThat(ergebnis.status()).as(ergebnis.ausgabe()).isEqualTo(1);
        return ergebnis.ausgabe();
    }

    private Befehlsaufruf spieleZurueck(String eingabe) throws Exception {
        return Befehlsaufruf.von(
                Rueckspielbefehl.NAME,
                eingabe,
                neueDatenbank,
                Map.of(
                        "WUEHLMAUS_HAUPTSCHLUESSEL",
                                neuesGeraet.resolve("hauptschluessel").toString(),
                        "WUEHLMAUS_ABLAGE", neuesGeraet.resolve("ablage").toString(),
                        "WUEHLMAUS_SICHERUNG_ORDNER",
                                neuesGeraet.resolve("ziel").toString(),
                        "WUEHLMAUS_SICHERUNG_PG_RESTORE", Datenbankcontainer.programm(neueDatenbank, "pg_restore")));
    }

    /** Mit den Rechten einer angemeldeten Person, wie im Betrieb. */
    private boolean sieht(UUID person) throws Exception {
        try (var verbindung = DriverManager.getConnection(
                        neueDatenbank.getJdbcUrl(), neueDatenbank.getUsername(), neueDatenbank.getPassword());
                var befehl = verbindung.createStatement()) {
            befehl.execute("set role wm_person");
            befehl.execute("set wm.person = '" + person + "'");
            try (var satz = befehl.executeQuery("select count(*) from dokument where id = '" + beschraenktes + "'")) {
                satz.next();
                return satz.getLong(1) == 1;
            }
        }
    }

    private List<String> datenbanken() {
        return neu("postgres")
                .sql("select datname::text from pg_database where not datistemplate order by 1")
                .query(String.class)
                .list();
    }

    private static JdbcClient neu(String datenbank) {
        return JdbcClient.create(new DriverManagerDataSource(
                neueDatenbank.getJdbcUrl().replace("/wuehlmaus", "/" + datenbank),
                neueDatenbank.getUsername(),
                neueDatenbank.getPassword()));
    }

    private Sicherungsspeicher speicher(Path wo) {
        return new Sicherungsspeicher(
                wo,
                new Chiffre(zugaenge.ableitung(Sicherungslauf.SCHLUESSELZWECK).orElseThrow()),
                json);
    }

    private static void ersetze(Sicherungsspeicher speicher, Verzeichnis echtes, Map<String, Long> zeilen)
            throws Exception {
        speicher.schliesseAb(new Verzeichnis(
                echtes.fassung(), echtes.zeit(), echtes.kennung(), echtes.dateien(), echtes.fehlende(), zeilen));
    }

    private Path finde(String endung) throws IOException {
        try (Stream<Path> alle = Files.walk(neuesGeraet.resolve("ziel"))) {
            return alle.filter(pfad -> pfad.toString().endsWith(endung))
                    .findFirst()
                    .orElseThrow();
        }
    }

    private static String sha256(String inhalt) throws IOException {
        return Pruefsumme.uebertrage(
                        new ByteArrayInputStream(inhalt.getBytes(StandardCharsets.UTF_8)),
                        OutputStream.nullOutputStream())
                .sha256();
    }
}
