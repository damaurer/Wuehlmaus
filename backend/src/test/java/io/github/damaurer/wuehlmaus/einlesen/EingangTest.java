package io.github.damaurer.wuehlmaus.einlesen;

import static io.github.damaurer.wuehlmaus.einlesen.BestandTest.warteBis;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.auftraege.NeuerAuftrag;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Archivierung;
import io.github.damaurer.wuehlmaus.dokumente.Dateibewegungen.Zustand;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dateiort;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dateiweg;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Einzelheiten;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Quellenart;
import io.github.damaurer.wuehlmaus.dokumente.Originale;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.dokumente.Zuordnungen;
import io.github.damaurer.wuehlmaus.dokumente.Zuordnungen.Vorschlag;
import io.github.damaurer.wuehlmaus.dokumente.Zuordnungen.Ziel;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/** Der Weg einer Datei vom Eingang ins Archiv und zurück, in einer echten Ablage. */
@SpringBootTest(
        properties = {
            "wuehlmaus.eingang.takt=50ms",
            "wuehlmaus.bestand.ruhe=200ms",
            "wuehlmaus.auftraege.nachfrage=50ms"
        })
@Import(Datenbankcontainer.class)
@DirtiesContext // Sonst legt die Überwachung den Ordner "Eingang" wieder an, während JUnit aufräumt.
class EingangTest {

    /** Wie weit das Verschieben war, als die Anwendung abstürzte. Eingetragen war es schon. */
    enum Abbruch {
        VOR_DEM_VERSCHIEBEN,
        BEIDE_NAMEN,
        LEERER_PLATZHALTER,
        VOLLSTAENDIGE_KOPIE,
        VOR_DEM_ABSCHLUSS
    }

    @TempDir
    private static Path ablage;

    @DynamicPropertySource
    static void ordner(DynamicPropertyRegistry angaben) {
        angaben.add("wuehlmaus.ablage", ablage::toString);
    }

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private TransactionTemplate transaktion;

    @Autowired
    private Zuordnungen zuordnungen;

    @Autowired
    private Archivierung archivierung;

    @Autowired
    private Auftraege auftraege;

    @Autowired
    private Dokumente dokumente;

    @Autowired
    private Originale originale;

    @Autowired
    private Eingangsueberwachung ueberwachung;

    @Autowired
    @Qualifier("arbeiter")
    private SmartLifecycle arbeiter;

    private Testdokumente daten;
    private UUID verwalter;

    /** Steht in jedem Inhalt und Dateinamen, damit sich die Tests nicht ins Gehege kommen. */
    private String marke;

    @BeforeEach
    void beginne() throws Exception {
        daten = new Testdokumente(jdbc);
        verwalter = Zugriff.alsDienst(() -> {
            jdbc.sql("""
                            insert into person (anmeldename, name, passwort_hash, rolle)
                            values ('erika', 'Erika', 'hash', 'verwalter') on conflict do nothing
                            """).update();
            return jdbc.sql("select id from person where anmeldename = 'erika'")
                    .query(UUID.class)
                    .single();
        });
        marke = UUID.randomUUID().toString().substring(0, 8);
        warteBis(() -> assertThat(ablage.resolve("Eingang")).isDirectory());
    }

    @AfterEach
    void laufeWeiter() {
        arbeiter.start();
        ueberwachung.start();
    }

    /** Sie soll nie im offenen Archiv liegen, auch wenn jemand sie nach dem Drucken in den Eingang legt. */
    @Test
    void eineNotfallmappeWirdKeinDokument() throws Exception {
        String inhalt = "Notfallmappe " + marke;
        daten.aendere("insert into ausgegebene_mappe (sha256) values (sha256(convert_to(?, 'UTF8')))", inhalt);
        Path datei = Files.writeString(ablage.resolve("Eingang/Mappe " + marke + ".txt"), inhalt);
        lege("Danach " + marke + ".txt", "Danach");
        warteAufDokument("Intern/Danach " + marke + ".txt");
        warteBis(() -> assertThat(vermerkt("Eingang/Mappe " + marke + ".txt")).isTrue());
        assertThat(datei).hasContent(inhalt);
        assertThat(orte(inhalt)).containsExactly("Eingang/Mappe " + marke + ".txt");
    }

    private boolean vermerkt(String pfad) {
        return Zugriff.alsDienst(() -> jdbc.sql(
                        "select exists (select from geloeschte_datei where pfad = sha256(convert_to(?, 'UTF8')))")
                .param(pfad)
                .query(Boolean.class)
                .single());
    }

    @Test
    void ausDemEingangKommtSieRichtigBenanntInsArchiv() throws Exception {
        String inhalt = lege("Scans/Scan " + marke + ".PDF", "Beitragsrechnung");
        UUID dokument = warteAufDokument("Intern/Scan " + marke + ".PDF");
        assertThat(einzelheiten(dokument).dokument().titel()).isEqualTo("Scan " + marke);
        assertThat(einzelheiten(dokument).eingaenge())
                .extracting(Dokumente.Eingang::quelle)
                .containsExactly(Quellenart.EINGANG);

        ordneZu(dokument, "Beitrag " + marke, 2025);

        String ziel = "Archiv/Gemeinsam/Versicherung/2025/2025-03-01 Muster AG - Beitrag " + marke + ".pdf";
        warteAufPfad(dokument, ziel);
        assertThat(orte(inhalt)).containsExactly(ziel);
        assertThat(Files.list(ablage.resolve("Eingang/Scans"))).isEmpty();
        assertThat(protokoll(dokument))
                .containsExactly(
                        "Eingang/Scans/Scan " + marke + ".PDF > Intern/Scan " + marke + ".PDF",
                        "Intern/Scan " + marke + ".PDF > " + ziel);
        assertThat(ueberwachung.hinweis()).isEmpty();
    }

    @Test
    void gleicherInhaltKommtZuDenDuplikaten() throws Exception {
        ueberwachung.stop();
        for (int i = 1; i <= 3; i++) {
            lege("Kopie " + i + " " + marke + ".txt", "gleich");
        }
        ueberwachung.start();

        warteBis(() -> assertThat(orte("gleich " + marke)).noneMatch(ort -> ort.startsWith("Eingang")));
        List<String> orte = orte("gleich " + marke);
        assertThat(orte).hasSize(3);
        assertThat(orte.stream().filter(ort -> ort.startsWith("Duplikate/"))).hasSize(2);
        String original = orte.stream()
                .filter(ort -> ort.startsWith("Intern/"))
                .findFirst()
                .orElseThrow();
        UUID dokument = warteAufDokument(original);
        warteBis(() -> assertThat(einzelheiten(dokument).dateien())
                .hasSize(3)
                .filteredOn(Dateiort::duplikat)
                .hasSize(2));

        // Nur das Original zieht weiter, und was danach kommt, ist auch ein Duplikat.
        ordneZu(dokument, "Gleich " + marke, 2025);
        warteBis(() -> assertThat(pfad(dokument)).startsWith("Archiv/"));
        lege("Kopie 4 " + marke + ".txt", "gleich");
        warteBis(() -> assertThat(einzelheiten(dokument).dateien()).hasSize(4));
        assertThat(pfad(dokument)).startsWith("Archiv/");
        assertThat(orte("gleich " + marke).stream().filter(ort -> ort.startsWith("Duplikate/")))
                .hasSize(3);
    }

    @Test
    void gleicheNamenBekommenEineNummerUndFremdesBleibtLiegen() throws Exception {
        String name = "2025-03-01 Muster AG - Beitrag " + marke;
        Path fremd = ablage.resolve("Archiv/Gemeinsam/Versicherung/2025/" + name + ".txt");
        Files.createDirectories(fremd.getParent());
        Files.writeString(fremd, "fremd " + marke);
        lege("Scan " + marke + ".txt", "erstes");
        UUID erstes = warteAufDokument("Intern/Scan " + marke + ".txt");
        lege("Scan " + marke + ".txt", "zweites");
        UUID zweites = warteAufDokument("Intern/Scan " + marke + " (2).txt");
        assertThat(zweites).isNotEqualTo(erstes);

        ordneZu(erstes, "Beitrag " + marke, 2025);
        warteBis(() -> assertThat(pfad(erstes)).endsWith("/" + name + " (2).txt"));
        ordneZu(zweites, "Beitrag " + marke, 2025);
        warteBis(() -> assertThat(pfad(zweites)).endsWith("/" + name + " (3).txt"));

        assertThat(fremd).hasContent("fremd " + marke);
        // Nach einem weiteren Auftrag bleibt alles, wo es ist.
        veranlasse(zweites);
        warteAufRuhe();
        assertThat(pfad(zweites)).endsWith("/" + name + " (3).txt");
    }

    @Test
    void zuruecknehmenStelltPfadUndNamenWiederHer() throws Exception {
        String inhalt = lege("Scan " + marke + ".txt", "zurück");
        UUID dokument = warteAufDokument("Intern/Scan " + marke + ".txt");
        ordneZu(dokument, "Beitrag " + marke, 2025);
        warteBis(() -> assertThat(pfad(dokument)).startsWith("Archiv/"));
        String archiv = pfad(dokument);

        nimmLetzteZurueck(dokument);
        warteAufPfad(dokument, "Intern/Scan " + marke + ".txt");
        assertThat(bewegungen(dokument))
                .extracting(Dateiweg::zustand)
                .containsExactly(Zustand.AUSGEFUEHRT, Zustand.ZURUECKGENOMMEN, Zustand.AUSGEFUEHRT);
        assertThat(bewegungen(dokument).getFirst().person()).isEqualTo("Erika");
        // Kein späterer Auftrag holt sie gegen den Willen der Person zurück.
        veranlasse(dokument);
        warteAufRuhe();
        assertThat(orte(inhalt)).containsExactly("Intern/Scan " + marke + ".txt");

        // Auch das Zurücklegen lässt sich zurücknehmen, und eine neue Zuordnung gilt wieder.
        nimmLetzteZurueck(dokument);
        warteAufPfad(dokument, archiv);
        nimmLetzteZurueck(dokument);
        warteAufPfad(dokument, "Intern/Scan " + marke + ".txt");
        ordneZu(dokument, "Beitrag " + marke, 2025);
        warteAufPfad(dokument, archiv);
        assertThat(orte(inhalt)).containsExactly(archiv);
    }

    @Test
    void auchDerWegAusDemEingangLaesstSichZuruecknehmen() throws Exception {
        String inhalt = lege("Post/Scan " + marke + ".txt", "Eingang");
        UUID dokument = warteAufDokument("Intern/Scan " + marke + ".txt");

        nimmLetzteZurueck(dokument);
        warteAufPfad(dokument, "Eingang/Post/Scan " + marke + ".txt");
        Thread.sleep(500);
        assertThat(orte(inhalt)).containsExactly("Eingang/Post/Scan " + marke + ".txt");

        // Erst wenn sie dort jemand ändert, kommt sie wieder herein, als dasselbe Dokument.
        Files.writeString(ablage.resolve("Eingang/Post/Scan " + marke + ".txt"), "geändert " + marke);
        warteAufPfad(dokument, "Intern/Scan " + marke + ".txt");
        assertThat(einzelheiten(dokument).dateien()).hasSize(1);
        assertThat(orte("geändert " + marke)).containsExactly("Intern/Scan " + marke + ".txt");
    }

    /** Sie liegt schon wieder im Eingang, eingetragen ist das aber erst einen Augenblick später. */
    @Test
    void waehrendDesZuruecklegensHoltDerEingangSieNichtWiederHerein() throws Exception {
        String inhalt = lege("Scan " + marke + ".txt", "unterwegs");
        UUID dokument = warteAufDokument("Intern/Scan " + marke + ".txt");
        warteAufRuhe();
        arbeiter.stop();

        nimmLetzteZurueck(dokument);
        Files.move(ablage.resolve("Intern/Scan " + marke + ".txt"), ablage.resolve("Eingang/Scan " + marke + ".txt"));
        // Ist die spätere Datei gefunden, hat ein ganzer Rundgang auch die zurückgelegte gesehen.
        lege("Später " + marke + ".txt", "danach");
        String funde = "select count(*) from fund where pfad = ?";
        warteBis(() ->
                assertThat(anzahl(funde, "Eingang/Später " + marke + ".txt")).isOne());
        assertThat(anzahl(funde, "Eingang/Scan " + marke + ".txt")).isZero();

        arbeiter.start();
        warteAufPfad(dokument, "Eingang/Scan " + marke + ".txt");
        warteAufDokument("Intern/Später " + marke + ".txt");
        assertThat(orte(inhalt)).containsExactly("Eingang/Scan " + marke + ".txt");
    }

    @Test
    void nurDieLetzteBewegungUndNurFuerBefugte() throws Exception {
        lege("Scan " + marke + ".txt", "Rechte");
        UUID dokument = warteAufDokument("Intern/Scan " + marke + ".txt");
        ordneZu(dokument, "Beitrag " + marke, 2025);
        warteBis(() -> assertThat(pfad(dokument)).startsWith("Archiv/"));
        List<Dateiweg> wege = bewegungen(dokument);
        assertThat(wege).extracting(Dateiweg::ruecknehmbar).containsExactly(true, false);
        assertThatThrownBy(() -> nimmZurueck(verwalter, dokument, wege.getLast()))
                .isInstanceOfSatisfying(
                        Abgelehnt.class, e -> assertThat(Deutsch.von(e.text())).contains("inzwischen woanders"));

        UUID max = daten.person("Max");
        daten.beschraenkeDokument(dokument, verwalter);
        assertThatThrownBy(() -> nimmZurueck(max, dokument, wege.getFirst())).isInstanceOf(NichtGefunden.class);

        // Beschränktes zieht aus dem offenen Archiv aus und lässt sich nicht dorthin zurücklegen.
        veranlasse(dokument);
        warteBis(() -> assertThat(pfad(dokument)).startsWith("Beschränkt/Gemeinsam/Versicherung/2025/"));
        Dateiweg letzte = bewegungen(dokument).getFirst();
        assertThat(letzte.ruecknehmbar()).isFalse();
        assertThatThrownBy(() -> nimmZurueck(verwalter, dokument, letzte))
                .isInstanceOfSatisfying(
                        Abgelehnt.class, e -> assertThat(Deutsch.von(e.text())).contains("beschränkt"));
    }

    /** Wer nur das offene Archiv sieht, findet weder die Datei noch den Namen ihres Ordners. */
    @Test
    void auchZurueckgelegtesVerlaesstDasOffeneArchivWennEsBeschraenktWird() throws Exception {
        String inhalt = lege("Scan " + marke + ".txt", "geheim");
        UUID dokument = warteAufDokument("Intern/Scan " + marke + ".txt");
        ordneZu(dokument, "Beitrag " + marke, 1987);
        String zuerst = "Archiv/Gemeinsam/Versicherung/1987/1987-03-01 Muster AG - Beitrag " + marke + ".txt";
        warteAufPfad(dokument, zuerst);
        ordneZu(dokument, "Beitrag " + marke, 1988);
        warteBis(() -> assertThat(pfad(dokument)).startsWith("Archiv/Gemeinsam/Versicherung/1988/"));
        assertThat(ablage.resolve("Archiv/Gemeinsam/Versicherung/1987")).doesNotExist();
        nimmLetzteZurueck(dokument);
        warteAufPfad(dokument, zuerst);

        daten.beschraenkeDokument(dokument, verwalter);
        gleicheBereicheAb();
        warteBis(() -> assertThat(pfad(dokument)).startsWith("Beschränkt/"));
        assertThat(orte(inhalt)).containsExactly(pfad(dokument));
        assertThat(ablage.resolve("Archiv/Gemeinsam/Versicherung/1987")).doesNotExist();
        assertThat(ablage.resolve("Archiv/Gemeinsam/Versicherung/1988")).doesNotExist();
        for (String ordner : List.of("Beschränkt", "Intern")) {
            assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(ablage.resolve(ordner))))
                    .isEqualTo("rwx------");
        }

        // Geöffnet kommt sie wieder ins Archiv, und zu den beschränkten lässt sie sich nicht zurücklegen.
        daten(() -> jdbc.sql("update dokument set beschraenkt_selbst = false where id = ?")
                .param(dokument)
                .update());
        gleicheBereicheAb();
        warteBis(() -> assertThat(pfad(dokument)).startsWith("Archiv/Gemeinsam/Versicherung/1988/"));
        Dateiweg letzte = bewegungen(dokument).getFirst();
        assertThat(letzte.ruecknehmbar()).isFalse();
        assertThatThrownBy(() -> nimmZurueck(verwalter, dokument, letzte))
                .isInstanceOfSatisfying(
                        Abgelehnt.class, e -> assertThat(Deutsch.von(e.text())).contains("nicht mehr beschränkt"));
    }

    /** Jede Änderung stellt eigene Aufträge ein. Keiner davon darf von dort losgehen, wo die Datei schon weg ist. */
    @Test
    void auchBeiVielenAenderungenHintereinanderBleibtKeinUmzugHaengen() throws Exception {
        lege("Scan " + marke + ".txt", "hin und her");
        UUID dokument = warteAufDokument("Intern/Scan " + marke + ".txt");
        ordneZu(dokument, "Beitrag " + marke, 2025);
        warteBis(() -> assertThat(pfad(dokument)).startsWith("Archiv/"));

        for (int i = 0; i < 300; i++) {
            boolean beschraenkt = i % 2 == 0;
            daten(() -> jdbc.sql("update dokument set beschraenkt_selbst = ? where id = ?")
                    .params(beschraenkt, dokument)
                    .update());
            veranlasse(dokument);
            veranlasse(dokument);
            Thread.sleep(10);
        }

        warteBis(() -> assertThat(anzahl("""
                        select count(*) from auftrag
                         where zustand in ('bereit', 'laeuft') and angaben ->> 'dokument' = ?
                           and art = 'dokument_ablegen' and letzter_fehler is null
                        """, dokument.toString())).isZero());
        assertThat(anzahl(
                        "select count(*) from auftrag where angaben ->> 'dokument' = ? and letzter_fehler is not null",
                        dokument.toString()))
                .isZero();
        assertThat(pfad(dokument)).startsWith("Archiv/");
        assertThat(ablage.resolve(pfad(dokument))).exists();
    }

    @Test
    void liegtAmAltenOrtEtwasAnderesBleibtAllesWieEsIst() throws Exception {
        String inhalt = lege("Scan " + marke + ".txt", "belegt");
        UUID dokument = warteAufDokument("Intern/Scan " + marke + ".txt");
        ordneZu(dokument, "Beitrag " + marke, 2025);
        warteBis(() -> assertThat(pfad(dokument)).startsWith("Archiv/"));
        String archiv = pfad(dokument);
        Path fremd = Files.writeString(ablage.resolve("Intern/Scan " + marke + ".txt"), "fremd " + marke);

        nimmLetzteZurueck(dokument);

        warteBis(() -> assertThat(bewegungen(dokument).getFirst().zustand()).isEqualTo(Zustand.GESCHEITERT));
        assertThat(pfad(dokument)).isEqualTo(archiv);
        assertThat(orte(inhalt)).containsExactly(archiv);
        assertThat(fremd).hasContent("fremd " + marke);
    }

    @ParameterizedTest
    @EnumSource
    void einAbbruchBeimHereinholenVerliertUndVerdoppeltNichts(Abbruch abbruch) throws Exception {
        arbeiter.stop();
        String von = "Eingang/Scan " + marke + ".txt";
        String nach = "Intern/Scan " + marke + ".txt";
        String inhalt = lege("Scan " + marke + ".txt", "Abbruch");
        warteBis(() -> assertThat(anzahl("select count(*) from fund where pfad = ?", von))
                .isOne());

        brichAb(abbruch, null, von, nach, inhalt);
        arbeiter.start();

        UUID dokument = warteAufDokument(nach);
        assertThat(orte(inhalt)).containsExactly(nach);
        assertThat(orte("")).isEmpty();
        assertThat(einzelheiten(dokument).dateien()).hasSize(1);
        assertThat(protokoll(dokument)).containsExactly(von + " > " + nach);
        assertThat(anzahl("select count(*) from fund where pfad = ?", von)).isZero();
    }

    @ParameterizedTest
    @EnumSource
    void einAbbruchBeimAblegenVerliertUndVerdoppeltNichts(Abbruch abbruch) throws Exception {
        String von = "Intern/Scan " + marke + ".txt";
        String nach = "Archiv/Gemeinsam/Versicherung/2025/2025-03-01 Muster AG - Beitrag " + marke + ".txt";
        String inhalt = lege("Scan " + marke + ".txt", "Abbruch");
        UUID dokument = warteAufDokument(von);
        arbeiter.stop();
        ordneZu(dokument, "Beitrag " + marke, 2025);

        UUID datei = daten(() -> jdbc.sql("select id from datei where pfad = ?")
                .param(von)
                .query(UUID.class)
                .single());
        brichAb(abbruch, datei, von, nach, inhalt);
        arbeiter.start();

        warteAufPfad(dokument, nach);
        assertThat(orte(inhalt)).containsExactly(nach);
        assertThat(orte("")).isEmpty();
        assertThat(protokoll(dokument)).last().isEqualTo(von + " > " + nach);
    }

    @Test
    void werNachDemVerschiebenNochSchreibtVerliertNichts() throws Exception {
        arbeiter.stop();
        String von = "Eingang/Scan " + marke + ".txt";
        String nach = "Intern/Scan " + marke + ".txt";
        String anfang = lege("Scan " + marke + ".txt", "Anfang");
        warteBis(() -> assertThat(anzahl("select count(*) from fund where pfad = ?", von))
                .isOne());
        brichAb(Abbruch.VOR_DEM_ABSCHLUSS, null, von, nach, anfang);
        Files.writeString(ablage.resolve(nach), anfang + " und Ende");
        // Inzwischen kommt unter demselben Namen schon die nächste an.
        lege("Scan " + marke + ".txt", "nächste");

        arbeiter.start();

        UUID dokument = warteAufDokument(nach);
        UUID naechstes = warteAufDokument("Intern/Scan " + marke + " (2).txt");
        assertThat(naechstes).isNotEqualTo(dokument);
        assertThat(orte(anfang + " und Ende")).containsExactly(nach);
        assertThat(orte("nächste " + marke)).containsExactly("Intern/Scan " + marke + " (2).txt");
    }

    @Test
    void waehrendDesUmzugsLaesstSieSichLesen() throws Exception {
        String inhalt = lege("Scan " + marke + ".txt", "lesen");
        String von = "Intern/Scan " + marke + ".txt";
        UUID dokument = warteAufDokument(von);
        arbeiter.stop();
        UUID datei = daten(() -> jdbc.sql("select id from datei where pfad = ?")
                .param(von)
                .query(UUID.class)
                .single());
        String nach = "Archiv/unterwegs " + marke + ".txt";
        brichAb(Abbruch.VOR_DEM_ABSCHLUSS, datei, von, nach, inhalt);

        assertThat(Zugriff.alsPerson(verwalter, () -> {
                    var original = originale.zu(dokument).getFirst();
                    try (var stream = originale.oeffne(original)) {
                        return new String(stream.readAllBytes());
                    }
                }))
                .isEqualTo(inhalt);
    }

    /** Trägt die Bewegung ein und stellt her, was ein Absturz an dieser Stelle hinterlässt. */
    private void brichAb(Abbruch abbruch, @Nullable UUID datei, String von, String nach, String inhalt)
            throws IOException {
        daten(() -> jdbc.sql("""
                        insert into dateibewegung (datei_id, von_pfad, nach_pfad, sha256)
                        values (cast(? as uuid), ?, ?, sha256(convert_to(?, 'UTF8')))
                        """).params(datei, von, nach, inhalt).update());
        Path quelle = ablage.resolve(von);
        Path ziel = ablage.resolve(nach);
        Files.createDirectories(ziel.getParent());
        switch (abbruch) {
            case VOR_DEM_VERSCHIEBEN -> {}
            case BEIDE_NAMEN -> Files.createLink(ziel, quelle);
            case LEERER_PLATZHALTER -> Files.createFile(ziel);
            case VOLLSTAENDIGE_KOPIE -> Files.copy(quelle, ziel);
            case VOR_DEM_ABSCHLUSS -> Files.move(quelle, ziel);
        }
    }

    private String lege(String pfad, String text) throws IOException {
        Path datei = ablage.resolve("Eingang").resolve(pfad);
        Files.createDirectories(datei.getParent());
        String inhalt = text + " " + marke;
        Files.writeString(datei, inhalt);
        return inhalt;
    }

    private void ordneZu(UUID dokument, String titel, int jahr) {
        daten(() -> transaktion.execute(status -> {
            UUID kategorie = jdbc.sql("select id from kategorie where name = 'Versicherung'")
                    .query(UUID.class)
                    .single();
            zuordnungen.ordneZu(
                    dokument,
                    new Vorschlag(
                            "Rechnung",
                            "Muster AG",
                            LocalDate.of(jahr, 3, 1),
                            null,
                            titel,
                            new Ziel(null, kategorie),
                            List.of(),
                            false,
                            false,
                            List.of()));
            return true;
        }));
    }

    private void veranlasse(UUID dokument) {
        daten(() -> {
            archivierung.veranlasse(dokument);
            return true;
        });
    }

    private void gleicheBereicheAb() {
        daten(() -> auftraege.stelleEin(NeuerAuftrag.fuer("bereiche_abgleichen")));
    }

    private void nimmLetzteZurueck(UUID dokument) {
        nimmZurueck(verwalter, dokument, bewegungen(dokument).getFirst());
    }

    private void nimmZurueck(UUID ich, UUID dokument, Dateiweg weg) {
        long nummer = daten.nummer(dokument);
        Zugriff.alsPerson(ich, () -> {
            dokumente.legeZurueck(ich, nummer, weg.id());
            return null;
        });
    }

    private UUID warteAufDokument(String pfad) throws Exception {
        warteBis(() -> assertThat(anzahl("select count(*) from datei where pfad = ?", pfad))
                .isOne());
        return daten(() -> jdbc.sql("select dokument_id from datei where pfad = ?")
                .param(pfad)
                .query(UUID.class)
                .single());
    }

    private void warteAufPfad(UUID dokument, String pfad) throws Exception {
        warteBis(() -> assertThat(pfad(dokument)).isEqualTo(pfad));
    }

    private void warteAufRuhe() throws Exception {
        warteBis(() -> assertThat(daten(() -> jdbc.sql("""
                        select count(*) from auftrag where art = 'dokument_ablegen' and zustand in ('bereit', 'laeuft')
                        """).query(Long.class).single()))
                .isZero());
    }

    private @Nullable String pfad(UUID dokument) {
        return einzelheiten(dokument).dokument().pfad();
    }

    private List<Dateiweg> bewegungen(UUID dokument) {
        return einzelheiten(dokument).bewegungen();
    }

    private Einzelheiten einzelheiten(UUID dokument) {
        long nummer = daten.nummer(dokument);
        return Zugriff.alsPerson(verwalter, () -> dokumente.einzelheiten(verwalter, nummer));
    }

    private List<String> protokoll(UUID dokument) {
        return daten(() -> jdbc.sql("""
                        select (vorher ->> 'pfad') || ' > ' || (nachher ->> 'pfad') from protokoll
                         where art = 'datei_verschoben' and dokument_id = ? order by id
                        """).param(dokument).query(String.class).list());
    }

    /** Alle Dateien der Ablage mit genau diesem Inhalt. */
    private static List<String> orte(String inhalt) throws IOException {
        try (Stream<Path> alles = Files.walk(ablage)) {
            return alles.filter(Files::isRegularFile)
                    .filter(datei -> {
                        try {
                            return Files.readString(datei).equals(inhalt);
                        } catch (IOException e) {
                            return false; // inzwischen verschoben
                        }
                    })
                    .map(datei -> ablage.relativize(datei).toString().replace('\\', '/'))
                    .sorted()
                    .toList();
        }
    }

    private long anzahl(String abfrage, String wert) {
        return daten(() -> jdbc.sql(abfrage).param(wert).query(Long.class).single());
    }

    private static <T> T daten(Supplier<T> arbeit) {
        return Zugriff.alsDienst(arbeit::get);
    }
}
