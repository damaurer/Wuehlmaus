package io.github.damaurer.wuehlmaus.sicherung;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.ablage.Pruefsumme;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.personen.Person;
import io.github.damaurer.wuehlmaus.sicherung.Sicherungen.Versuch;
import io.github.damaurer.wuehlmaus.sicherung.Sicherungsspeicher.Datei;
import io.github.damaurer.wuehlmaus.sicherung.Sicherungsspeicher.Verzeichnis;
import io.github.damaurer.wuehlmaus.sicherung.Sicherungsziel.Zustand;
import io.github.damaurer.wuehlmaus.zugaenge.Zugaenge;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Sichert eine echte Datenbank samt Ablage und spielt beides in eine leere zurück. */
@SpringBootTest(properties = {"wuehlmaus.auftraege.nachfrage=50ms", "wuehlmaus.eingang.takt=1h"})
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class SicherungTest {

    private static final String GEHEIM = "Zaunkönigsteuer";

    @TempDir
    private static Path ordner;

    @DynamicPropertySource
    static void ordner(DynamicPropertyRegistry angaben) throws IOException {
        Path schluessel = ordner.resolve("hauptschluessel");
        Files.writeString(schluessel, "1:" + Base64.getEncoder().encodeToString(new byte[32]));
        Files.createDirectories(ordner.resolve("ablage"));
        Files.createDirectories(ordner.resolve("ziel"));
        angaben.add("wuehlmaus.hauptschluessel", schluessel::toString);
        angaben.add("wuehlmaus.ablage", () -> ordner.resolve("ablage").toString());
        angaben.add("wuehlmaus.sicherung.ordner", () -> ordner.resolve("ziel").toString());
        angaben.add("wuehlmaus.auf-dem-geraet.sicherung", () -> "/mnt/anderes gerät");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper json;

    @Autowired
    private Sicherungen sicherungen;

    @Autowired
    private Zugaenge zugaenge;

    @Autowired
    private PostgreSQLContainer datenbank;

    @MockitoSpyBean
    private Sicherungsziel ziel;

    @MockitoSpyBean
    private Datenbankabzug abzug;

    private Testdokumente daten;
    private UUID verwalterin;

    @BeforeEach
    void leeresZiel() throws Exception {
        daten = new Testdokumente(jdbc);
        await().untilAsserted(() -> assertThat(ablage(".wuehlmaus-ablage")).exists());
        Zugriff.alsDienst(() -> {
            jdbc.sql("delete from auftrag where art = 'sicherung_erstellen'").update();
            jdbc.sql("delete from versandkarte").update();
            jdbc.sql("delete from email").update();
            jdbc.sql("delete from sicherung").update();
            jdbc.sql("delete from einstellung where schluessel = 'sicherung'").update();
            return jdbc.sql("delete from datei").update();
        });
        leere(ordner.resolve("ziel"));
        Files.createDirectories(ablage("Eingang"));
        verwalterin = daten.person("Erika");
        Zugriff.alsDienst(() -> jdbc.sql("update person set rolle = 'verwalter' where id = ?")
                .param(verwalterin)
                .update());
    }

    @AfterEach
    void raeumeAuf() throws IOException {
        leere(ablage("Archiv"));
        leere(ablage("Eingang"));
    }

    @Test
    void eineSicherungLaesstSichVollstaendigZurueckspielen() throws Exception {
        UUID dokument = daten.dokument(daten.ordner(null), null);
        lege(dokument, "Archiv/Erika/Steuern/Bescheid.pdf", GEHEIM);
        lege(dokument, "Archiv/Erika/Steuern/Kopie.pdf", GEHEIM);
        lege(daten.dokument(null, null), "Intern/Groß.bin", "x".repeat(200_000));
        Files.writeString(ablage("Eingang/Scan.pdf"), "noch nicht aufgenommen");
        aendere("update dokument set titel = ? where id = ?", GEHEIM, dokument);

        richteEin();
        Versuch versuch = warteAufVersuch();
        assertThat(versuch.gelungen()).as("%s", versuch.grund()).isTrue();
        assertThat(versuch.dateien()).isEqualTo(4);
        assertThat(versuch.fehlende()).isZero();

        // Ohne Schlüssel ist weder ein Name noch ein Inhalt zu erkennen.
        String hauptschluessel = Files.readString(ordner.resolve("hauptschluessel"));
        for (Path datei : dateien(ordner.resolve("ziel"))) {
            assertThat(datei.toString()).doesNotContain("Bescheid", "Erika", "Steuern", sha256(GEHEIM));
            assertThat(new String(Files.readAllBytes(datei), StandardCharsets.UTF_8))
                    .doesNotContain(GEHEIM, "Bescheid", "PGDMP", hauptschluessel.substring(2));
        }

        // Gleiches liegt nur einmal da, und eine zweite Sicherung schreibt nur, was neu ist.
        Sicherungsspeicher speicher = speicher();
        assertThat(speicher.vorhandene()).hasSize(3);
        Verzeichnis verzeichnis = speicher.liesVerzeichnis(speicher.zeiten().getFirst());
        assertThat(verzeichnis.dateien())
                .extracting(Datei::pfad)
                .containsExactlyInAnyOrder(
                        "Archiv/Erika/Steuern/Bescheid.pdf",
                        "Archiv/Erika/Steuern/Kopie.pdf",
                        "Intern/Groß.bin",
                        "Eingang/Scan.pdf");
        for (Datei datei : verzeichnis.dateien()) {
            assertThat(speicher.liesInhalt(new Pruefsumme(datei.sha256())))
                    .hasBinaryContent(Files.readAllBytes(ablage(datei.pfad())));
        }

        JdbcClient leere = spieleZurueck(speicher, verzeichnis.zeit());
        for (String tabelle : List.of("person", "ordner", "dokument", "datei", "protokoll", "einstellung")) {
            String abfrage = "select md5(coalesce(string_agg(t::text, '' order by t::text), '')) from %s t";
            assertThat(leere.sql(abfrage.formatted(tabelle)).query(String.class).single())
                    .as(tabelle)
                    .isEqualTo(alsDienst(abfrage.formatted(tabelle)));
        }
        // Zu jeder Datei, die die Datenbank kennt, gibt es den Inhalt, und der Zeilenschutz gilt.
        assertThat(leere.sql("select encode(sha256, 'hex') from datei")
                        .query(String.class)
                        .list())
                .hasSize(3)
                .allSatisfy(summe ->
                        assertThat(speicher.liesInhalt(new Pruefsumme(summe))).isNotNull());
        assertThat(leere.sql("select relrowsecurity from pg_class where relname = 'dokument'")
                        .query(Boolean.class)
                        .single())
                .isTrue();
    }

    @Test
    void werWaehrendDessenUmziehtFehltNicht() throws Exception {
        UUID dokument = daten.dokument(null, null);
        lege(dokument, "Archiv/vorher.txt", "zieht um");
        doAnswer(aufruf -> {
                    Object ergebnis = aufruf.callRealMethod();
                    Files.move(ablage("Archiv/vorher.txt"), ablage("Archiv/nachher.txt"));
                    // Am alten Ort liegt schon wieder etwas anderes.
                    Files.writeString(ablage("Archiv/vorher.txt"), "andere Datei");
                    aendere("update datei set pfad = 'Archiv/nachher.txt' where dokument_id = ?", dokument);
                    return ergebnis;
                })
                .when(abzug)
                .schreibe(any(), any(OutputStream.class));

        richteEin();
        assertThat(warteAufVersuch().gelungen()).isTrue();
        Verzeichnis verzeichnis = speicher().liesVerzeichnis(speicher().zeiten().getFirst());
        // Der Pfad ist der, den die gesicherte Datenbank nennt, und der Inhalt gehört dazu.
        assertThat(verzeichnis.dateien()).containsExactly(new Datei("Archiv/vorher.txt", sha256("zieht um")));
    }

    @Test
    void originaleVonEMailsSindDabei() throws Exception {
        String pfad = "Intern/Nachrichten/ab/x.eml";
        Files.createDirectories(ablage(pfad).getParent());
        Files.writeString(ablage(pfad), GEHEIM);
        aendere("""
                with q as (insert into quelle (art, name, besitz, person_id)
                             values ('postfach', 'vera@example.org', 'person', ?) returning id)
                insert into postfach (id, rechner, port, verschluesselung, benutzer, nur_fuer_mich)
                select id, 'x', 993, 'tls', 'x', true from q
                """, verwalterin);
        aendere("""
                insert into email (postfach_id, schluessel, ergebnis, person_id, nur_fuer_mich, pfad, sha256, groesse)
                select p.id, 'x', 'aufgenommen', q.person_id, true, ?, sha256(convert_to(?, 'UTF8')), 1
                  from postfach p join quelle q on q.id = p.id
                """, pfad, GEHEIM);
        String verschickt = "Intern/Verschickt/x.eml";
        Files.createDirectories(ablage(verschickt).getParent());
        Files.writeString(ablage(verschickt), "Verschickt");
        aendere("""
                with k as (insert into versandkarte (person_id, postfach_id, empfaenger, betreff, text)
                             select ?, id, 'x@example.org', 'x', 'x' from postfach order by id desc limit 1 returning id, person_id)
                insert into sendung (id, karte_id, person_id, pruefwert, nachricht_id, zustand, pfad, sha256, groesse)
                select gen_random_uuid(), id, person_id, 'x', 'x', 'gesendet', ?, sha256(convert_to(?, 'UTF8')), 1 from k
                """, verwalterin, verschickt, "Verschickt");
        richteEin();
        assertThat(warteAufVersuch().gelungen()).isTrue();
        assertThat(speicher().liesVerzeichnis(speicher().zeiten().getFirst()).dateien())
                .containsExactlyInAnyOrder(
                        new Datei(pfad, sha256(GEHEIM)), new Datei(verschickt, sha256("Verschickt")));
    }

    @Test
    void eineFehlendeDateiHaeltSieNichtAufSiehtAberJeder() throws Exception {
        lege(daten.dokument(null, null), "Archiv/da.txt", "da");
        lege(daten.dokument(null, null), "Archiv/weg.txt", "weg");
        Files.delete(ablage("Archiv/weg.txt"));
        richteEin();
        Versuch versuch = warteAufVersuch();
        assertThat(versuch.gelungen()).isTrue();
        assertThat(versuch.dateien()).isEqualTo(1);
        assertThat(versuch.fehlende()).isEqualTo(1);
        assertThat(hinweis()).contains("fehlt");
    }

    @Test
    void wasInzwischenJemandEndgueltigLoeschtFehltNicht() throws Exception {
        lege(daten.dokument(null, null), "Archiv/da.txt", "da");
        UUID geloescht = daten.dokument(null, null);
        lege(geloescht, "Archiv/weg.txt", "weg");
        // Nach dem Abzug der Datenbank, bevor die Dateien an der Reihe sind.
        doAnswer(aufruf -> {
                    Files.deleteIfExists(ablage("Archiv/weg.txt"));
                    aendere("delete from dokument where id = ?", geloescht);
                    return 0L;
                })
                .when(ziel)
                .freierPlatz();
        richteEin();
        Versuch versuch = warteAufVersuch();
        assertThat(versuch.gelungen()).isTrue();
        assertThat(versuch.fehlende()).isZero();
        assertThat(hinweis()).isEmpty();
        // Die gesicherte Datenbank kennt es noch, beim Zurückspielen darf das nicht überraschen.
        assertThat(speicher().liesVerzeichnis(speicher().zeiten().getFirst()).fehlende())
                .containsExactly("Archiv/weg.txt");
    }

    @Test
    void einVollesZielFuehrtZurWarnungUndZuEinemNeuenVersuch() throws Exception {
        lege(daten.dokument(null, null), "Archiv/gross.txt", "zu groß dafür");
        doReturn(5L).when(ziel).freierPlatz();
        richteEin();
        assertThat(warteAufVersuch().gelungen()).isFalse();
        assertThat(hinweis()).contains("Sicherung ist gescheitert").contains("voll");
        assertThat(neuigkeit(verwalterin)).isTrue();
        assertThat(neuigkeit(daten.person("Max"))).isFalse();
        assertThat(speicher().zeiten()).isEmpty();
        assertThat(alsDienst("""
                        select angaben ->> 'wiederholung' from auftrag
                         where art = 'sicherung_erstellen' and zustand = 'bereit'
                           and fruehestens_am between now() + interval '50 min' and now() + interval '61 min'
                        """)).isEqualTo("1");

        // Gibt es wieder Platz, verschwindet die Warnung, und die Wiederholung hat nichts mehr zu tun.
        doReturn(1_000_000L).when(ziel).freierPlatz();
        sende(post("/api/sicherung"), 204);
        await().untilAsserted(() -> assertThat(letzter().gelungen()).isTrue());
        assertThat(hinweis()).isEmpty();
        assertThat(neuigkeit(verwalterin)).isFalse();
        aendere("update auftrag set fruehestens_am = now() where art = 'sicherung_erstellen' and zustand = 'bereit'");
        await().untilAsserted(() -> assertThat(lage().get("laeuft").asBoolean()).isFalse());
        assertThat(alsDienst("select count(*)::text from sicherung")).isEqualTo("2");
    }

    @Test
    void einZielDasFehltFuehrtZurWarnungUndEntstehtNichtVonSelbstNeu() throws Exception {
        richteEin();
        assertThat(warteAufVersuch().gelungen()).isTrue();
        leere(ordner.resolve("ziel")); // wie eine Freigabe, die nicht eingehängt ist
        assertThat(lage().get("zustand").asString()).isEqualTo("KENNZEICHEN_FEHLT");

        sende(post("/api/sicherung"), 204);
        await().untilAsserted(() -> assertThat(letzter().gelungen()).isFalse());
        assertThat(hinweis()).contains("nicht eingehängt");
        assertThat(dateien(ordner.resolve("ziel"))).isEmpty();
        // Die letzte gelungene bleibt sichtbar.
        assertThat(lage().get("letzte")).isNotNull();

        // Ein neues, leeres Ziel lässt sich bestätigen.
        richteEin();
        await().untilAsserted(() -> assertThat(letzter().gelungen()).isTrue());
        assertThat(hinweis()).isEmpty();
    }

    @Test
    void scheitertDieDatenbankGibtEsKeineSicherung() throws Exception {
        doAnswer(aufruf -> {
                    new Datenbankabzug("false", besitzer()).schreibe(aufruf.getArgument(0), aufruf.getArgument(1));
                    return null;
                })
                .when(abzug)
                .schreibe(any(), any(OutputStream.class));
        richteEin();
        assertThat(warteAufVersuch().gelungen()).isFalse();
        assertThat(hinweis()).contains("Datenbank");
        assertThat(speicher().zeiten()).isEmpty();
    }

    @Test
    void warntWennNichtsEingerichtetOderDieLetzteAlt() throws Exception {
        assertThat(hinweis()).contains("keine Sicherung");
        assertThat(neuigkeit(verwalterin)).isFalse();
        JsonNode vorher = lage();
        assertThat(vorher.get("zustand").asString()).isEqualTo("NEU");
        assertThat(vorher.get("einrichtbar").asBoolean()).isTrue();
        assertThat(vorher.get("ordner").asString()).isEqualTo("/mnt/anderes gerät");
        assertThat(vorher.has("warnung")).isFalse();
        assertThat(vorher.has("zeile")).isFalse();
        sende(post("/api/sicherung"), 409);

        richteEin();
        warteAufVersuch();
        assertThat(hinweis()).isEmpty();
        aendere("update sicherung set beendet_am = beendet_am - interval '2 days'");
        assertThat(hinweis()).isEmpty();
        aendere("update sicherung set beendet_am = beendet_am - interval '2 days'");
        assertThat(hinweis()).contains("4 Tage");
        aendere("update person set angelegt_am = now() - interval '9 days' where id = ?", verwalterin);
        assertThat(neuigkeit(verwalterin)).isTrue();
    }

    @Test
    void nurDerVerwalterDarfSieSehenUndAendern() throws Exception {
        for (var anfrage : List.of(get("/api/sicherung"), post("/api/sicherung"), put("/api/sicherung/ziel"))) {
            mockMvc.perform(anfrage.with(angemeldet()).with(csrf())).andExpect(status().isForbidden());
        }
        assertThat(dateien(ordner.resolve("ziel"))).isEmpty();
    }

    private void lege(UUID dokument, String pfad, String inhalt) throws IOException {
        Path datei = ablage(pfad);
        Files.createDirectories(datei.getParent());
        Files.writeString(datei, inhalt);
        aendere("""
                insert into datei (dokument_id, ablage_id, pfad, sha256, groesse, mime)
                select ?, id, ?, decode(?, 'hex'), ?, 'text/plain' from ablage
                """, dokument, pfad, sha256(inhalt), Files.size(datei));
    }

    /** So, wie es auch auf einem neuen Gerät geht: leere Datenbank, die beiden Rollen, pg_restore. */
    private JdbcClient spieleZurueck(Sicherungsspeicher speicher, Instant zeit) throws Exception {
        byte[] abzug = speicher.liesDatenbank(zeit).readAllBytes();
        datenbank.copyFileToContainer(Transferable.of(abzug), "/tmp/abzug");
        for (String befehl : List.of(
                "createdb -U wuehlmaus zurueck", "pg_restore -U wuehlmaus --exit-on-error -d zurueck /tmp/abzug")) {
            var ergebnis = datenbank.execInContainer("sh", "-c", befehl);
            assertThat(ergebnis.getExitCode()).as(ergebnis.getStderr()).isZero();
        }
        return alsBesitzer(datenbank.getJdbcUrl().replace("/wuehlmaus", "/zurueck"));
    }

    private JdbcClient alsBesitzer(String adresse) {
        return JdbcClient.create(
                new DriverManagerDataSource(adresse, datenbank.getUsername(), datenbank.getPassword()));
    }

    private DataSourceProperties besitzer() {
        var angaben = new DataSourceProperties();
        angaben.setUrl(datenbank.getJdbcUrl());
        angaben.setUsername(datenbank.getUsername());
        angaben.setPassword(datenbank.getPassword());
        return angaben;
    }

    private Sicherungsspeicher speicher() {
        return new Sicherungsspeicher(
                ordner.resolve("ziel"),
                new Chiffre(zugaenge.ableitung(Sicherungslauf.SCHLUESSELZWECK).orElseThrow()),
                json);
    }

    private void richteEin() throws Exception {
        sende(put("/api/sicherung/ziel"), 204);
        assertThat(lage().get("zustand").asString()).isEqualTo(Zustand.BEREIT.name());
    }

    private Versuch warteAufVersuch() {
        await().atMost(Duration.ofSeconds(30)).until(() -> letzter() != null);
        return letzter();
    }

    private Versuch letzter() {
        return Zugriff.alsDienst(() -> sicherungen.letzterVersuch(false)).orElse(null);
    }

    private String hinweis() {
        return Zugriff.alsDienst(sicherungen::hinweis).map(Deutsch::von).orElse("");
    }

    private JsonNode lage() throws Exception {
        return json.readTree(sende(get("/api/sicherung"), 200));
    }

    private boolean neuigkeit(UUID person) throws Exception {
        return mockMvc.perform(get("/api/neuigkeiten").with(angemeldet(person, Person.Rolle.VERWALTER)))
                .andReturn()
                .getResponse()
                .getContentAsString()
                .contains("\"neuigkeit.sicherung\"");
    }

    private String sende(MockHttpServletRequestBuilder anfrage, int erwartet) throws Exception {
        return mockMvc.perform(anfrage.with(angemeldet(verwalterin, Person.Rolle.VERWALTER))
                        .with(csrf()))
                .andExpect(status().is(erwartet))
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
    }

    /** An der Anwendung vorbei, auch während sie selbst eine Transaktion offen hat. */
    private void aendere(String befehl, Object... werte) {
        alsBesitzer(datenbank.getJdbcUrl()).sql(befehl).params(werte).update();
    }

    private String alsDienst(String abfrage) {
        return Zugriff.alsDienst(
                () -> jdbc.sql(abfrage).query(String.class).optional().orElse(null));
    }

    private static Path ablage(String pfad) {
        return ordner.resolve("ablage").resolve(pfad);
    }

    private static String sha256(String inhalt) throws IOException {
        return Pruefsumme.uebertrage(
                        new ByteArrayInputStream(inhalt.getBytes(StandardCharsets.UTF_8)),
                        OutputStream.nullOutputStream())
                .sha256();
    }

    private static List<Path> dateien(Path wo) throws IOException {
        try (Stream<Path> alle = Files.walk(wo)) {
            return alle.filter(Files::isRegularFile).toList();
        }
    }

    private static void leere(Path wo) throws IOException {
        if (!Files.exists(wo)) {
            return;
        }
        List<Path> alles;
        try (Stream<Path> inhalt = Files.walk(wo)) {
            alles = inhalt.filter(pfad -> !pfad.equals(wo)).collect(Collectors.toList());
        }
        for (Path pfad : alles.reversed()) {
            Files.delete(pfad);
        }
    }
}
