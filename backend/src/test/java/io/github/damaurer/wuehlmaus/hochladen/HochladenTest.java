package io.github.damaurer.wuehlmaus.hochladen;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.ablage.Zwischenlager;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.hochladen.Hochladungen.Hochladebeginn;
import io.github.damaurer.wuehlmaus.hochladen.Hochladungen.Hochladefortschritt;
import io.github.damaurer.wuehlmaus.hochladen.Hochladungen.Hochladeproblem;
import io.github.damaurer.wuehlmaus.hochladen.Hochladungen.Hochladestand;
import io.github.damaurer.wuehlmaus.hochladen.HochladungenController.NeueHochladung;
import io.github.damaurer.wuehlmaus.personen.Person.Rolle;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.unit.DataSize;
import tools.jackson.databind.json.JsonMapper;

/** Vom Browser bis zum Dokument, über dieselben Adressen und mit einer echten Ablage. */
@SpringBootTest(
        properties = {
            "wuehlmaus.auftraege.nachfrage=50ms",
            "wuehlmaus.hochladen.datei-hoechstens=20MB",
            "wuehlmaus.hochladen.entpackt-hoechstens=5MB",
            "wuehlmaus.hochladen.archiv-eintraege=50",
            "wuehlmaus.hochladen.frei-lassen=1MB"
        })
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class HochladenTest {

    @TempDir
    private static Path oben;

    private static Path ablage;

    @DynamicPropertySource
    static void ordner(DynamicPropertyRegistry angaben) throws IOException {
        ablage = Files.createDirectories(oben.resolve("darin/ablage"));
        angaben.add("wuehlmaus.ablage", ablage::toString);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JsonMapper json;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private TransactionTemplate transaktion;

    @Autowired
    private Zwischenlager lager;

    @Autowired
    private Auftraege auftraege;

    @Autowired
    private Hochladungsaufnahme aufnahme;

    @Autowired
    private Hochladungsende ende;

    private UUID erika;
    private UUID max;
    private UUID stapel;

    /** Steht in jedem Inhalt, damit sich die Tests nicht ins Gehege kommen. */
    private String marke;

    @BeforeEach
    void beginne() throws IOException {
        Testdokumente daten = new Testdokumente(jdbc);
        erika = daten.person("Erika");
        max = daten.person("Max");
        stapel = UUID.randomUUID();
        marke = UUID.randomUUID().toString();
        await().ignoreExceptions().until(() -> lager.frei() > 0);
        for (String rest : imLager()) {
            lager.entferne(rest);
        }
    }

    @Test
    void zweihundertDateienKommenVollstaendigUndOhneDoppelteAn() throws Exception {
        List<Callable<Void>> alle = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            // Zehn haben denselben Inhalt wie eine andere, alle liegen in gleichnamigen Dateien.
            byte[] inhalt = text("Beleg " + i % 190);
            String name = "Belege/" + i + "/Scan.txt";
            alle.add(() -> {
                Hochladebeginn beginn = beginne(erika, name, inhalt.length);
                // Die erste Antwort ging verloren, der Browser fragt noch einmal.
                assertThat(beginne(erika, name, inhalt.length).id()).isEqualTo(beginn.id());
                sende(erika, beginn.id(), 0, inhalt);
                assertThat(sende(erika, beginn.id(), 0, inhalt).empfangen()).isEqualTo(inhalt.length);
                return null;
            });
        }
        try (var gleichzeitig = Executors.newFixedThreadPool(4)) {
            for (Future<Void> eine : gleichzeitig.invokeAll(alle)) {
                eine.get();
            }
        }

        Hochladestand stand = warteAufEnde(erika);
        assertThat(stand.neu()).isEqualTo(190);
        assertThat(stand.schonDa()).isEqualTo(10);
        assertThat(stand.anzahlProbleme()).isZero();
        assertThat(dokumente(erika)).hasSize(190);
        assertThat(inhalte()).hasSize(190).doesNotHaveDuplicates();
        assertThat(imLager()).isEmpty();
    }

    /** Sie soll nie im offenen Archiv liegen, auch nicht in einem ZIP versteckt. */
    @Test
    void eineNotfallmappeWirdKeinDokument() throws Exception {
        byte[] mappe = text("Notfallmappe");
        Zugriff.alsDienst(() -> jdbc.sql("insert into ausgegebene_mappe (sha256) values (sha256(?))")
                .param(mappe)
                .update());
        lade(erika, "Notfallmappe.pdf", mappe);
        lade(erika, "Alles.zip", zip(Map.entry("Mappe.pdf", mappe), Map.entry("Brief.txt", text("Brief"))));

        Hochladestand stand = warteAufEnde(erika);
        assertThat(stand.neu()).isOne();
        assertThat(gruende(stand))
                .containsExactlyInAnyOrder(
                        "Notfallmappe.pdf: hochladen.problem.notfallmappe",
                        "Mappe.pdf: hochladen.problem.notfallmappe");
        assertThat(dokumente(erika)).hasSize(1);
        assertThat(imLager()).isEmpty();
    }

    @Test
    void nachEinemAbbruchGehtEsNachDemLetztenStueckWeiter() throws Exception {
        byte[] inhalt = new byte[2 * Hochladungen.STUECK + 1000];
        new Random(54).nextBytes(inhalt);
        Hochladebeginn beginn = beginne(erika, "Film.bin", inhalt.length);
        assertThat(beginn.empfangen()).isZero();
        assertThat(beginn.stueck()).isEqualTo(Hochladungen.STUECK);
        sende(erika, beginn.id(), 0, Arrays.copyOf(inhalt, Hochladungen.STUECK));

        // Am nächsten Tag wählt sie die Datei noch einmal aus.
        stapel = UUID.randomUUID();
        Hochladebeginn wieder = beginne(erika, "Film.bin", inhalt.length);
        assertThat(wieder).isEqualTo(new Hochladebeginn(beginn.id(), Hochladungen.STUECK, Hochladungen.STUECK));
        assertThat(stand(erika).offen()).isOne();
        // Ein Stück an der falschen Stelle verfällt, und die Antwort sagt, wo es weitergeht.
        assertThat(sende(erika, beginn.id(), 7, new byte[10]).empfangen()).isEqualTo(Hochladungen.STUECK);
        // Mehr, als angekündigt war, geht nicht.
        sende(erika, beginn.id(), Hochladungen.STUECK, new byte[Hochladungen.STUECK + 1], 400);
        sende(
                erika,
                beginn.id(),
                Hochladungen.STUECK,
                Arrays.copyOfRange(inhalt, Hochladungen.STUECK, 2 * Hochladungen.STUECK));
        sende(erika, beginn.id(), 2L * Hochladungen.STUECK, new byte[1001], 400);
        sende(
                erika,
                beginn.id(),
                2L * Hochladungen.STUECK,
                Arrays.copyOfRange(inhalt, 2 * Hochladungen.STUECK, inhalt.length));

        assertThat(warteAufEnde(erika).neu()).isOne();
        assertThat(Files.readAllBytes(dateien(erika).getFirst())).isEqualTo(inhalt);
    }

    @Test
    void fehltDasZwischenlagerBeginntDieDateiVonVorn() throws Exception {
        byte[] inhalt = new byte[Hochladungen.STUECK + 5];
        Hochladebeginn beginn = beginne(erika, marke, inhalt.length);
        sende(erika, beginn.id(), 0, Arrays.copyOf(inhalt, Hochladungen.STUECK));
        lager.entferne(beginn.id().toString());

        assertThat(sende(erika, beginn.id(), Hochladungen.STUECK, new byte[5]).empfangen())
                .isZero();
    }

    @Test
    void abbrechenVerwirftNurWasNochNichtGanzDaIst() throws Exception {
        lade(erika, "fertig.txt", text("fertig"));
        warteAufEnde(erika);
        Hochladebeginn offen = beginne(erika, "offen.txt", 100);
        sende(erika, offen.id(), 0, new byte[50]);
        assertThat(imLager()).contains(offen.id().toString());

        mockMvc.perform(delete("/api/hochladungen/stapel/" + stapel)
                        .with(angemeldet(max, Rolle.NUTZER))
                        .with(csrf()))
                .andExpect(status().isNoContent());
        assertThat(stand(erika).offen()).isOne();
        mockMvc.perform(delete("/api/hochladungen/stapel/" + stapel)
                        .with(angemeldet(erika, Rolle.NUTZER))
                        .with(csrf()))
                .andExpect(status().isNoContent());

        assertThat(stand(erika)).isEqualTo(new Hochladestand(0, 0, 1, 0, 0, 0, List.of()));
        assertThat(imLager()).doesNotContain(offen.id().toString());
        sende(erika, offen.id(), 50, new byte[50], 404);
    }

    @Test
    void bisZurZuordnungSiehtNurDieHochladendePersonDasDokument() throws Exception {
        lade(erika, "Brief.txt", text("Brief"));
        warteAufEnde(erika);

        UUID dokument = dokumente(erika).getFirst();
        assertThat(sichtbarFuer(dokument)).containsExactly(erika);
        assertThat(titel(dokument)).isEqualTo("Brief");
        assertThat(alsDienst(
                        "select q.art from herkunft h join quelle q on q.id = h.quelle_id where h.dokument_id = ?",
                        dokument))
                .containsExactly("hochgeladen");

        // Von anderen erfährt niemand etwas, auch nicht mit deren Kennungen.
        Hochladebeginn offen = beginne(erika, "zweite.txt", 5);
        sende(max, offen.id(), 0, new byte[5], 404);
        assertThat(stand(max)).isEqualTo(new Hochladestand(0, 0, 0, 0, 0, 0, List.of()));

        // Max hat denselben Brief. Dass es ihn schon gibt, erfährt er nicht.
        lade(max, "Brief.txt", text("Brief"));
        assertThat(warteAufEnde(max).neu()).isOne();
        assertThat(sichtbarFuer(dokument)).containsExactly(erika);
        // Erika dagegen schon.
        stapel = UUID.randomUUID();
        lade(erika, "Kopie.txt", text("Brief"));
        assertThat(warteAufEnde(erika).schonDa()).isOne();
    }

    @Test
    void nichtsZuUebertragenIstAuchEineAntwort() throws Exception {
        assertThat(beginne(erika, "Fotos/.DS_Store", 10).id()).isNull();
        assertThat(beginne(erika, "Fotos/@eaDir/Bild.jpg", 10).id()).isNull();
        assertThat(beginne(erika, "tmp/Bild.jpg", 10).id()).isNotNull();
        assertThat(beginne(erika, "leer.pdf", 0).id()).isNull();
        assertThat(beginne(erika, "Urlaub.mov", 20 << 20 | 1).id()).isNull();

        Hochladestand stand = stand(erika);
        assertThat(stand.hilfsdateien()).isEqualTo(2);
        assertThat(stand.anzahlProbleme()).isEqualTo(2);
        assertThat(gruende(stand))
                .containsExactly("leer.pdf: hochladen.problem.leer", "Urlaub.mov: hochladen.problem.zuGross");
        for (String name : List.of(" ", "\u200b", "x".repeat(1001))) {
            beginne(erika, name, 1, 400);
        }
        beginne(erika, "negativ", -1, 400);
    }

    @Test
    void ausEinemArchivWirdJedeDateiEinDokument() throws Exception {
        byte[] archiv = zip(
                Map.entry("Steuer/", new byte[0]),
                Map.entry("Steuer/Bescheid für 2024.txt", text("Bescheid")),
                Map.entry("Steuer/Kopie.txt", text("Bescheid")),
                Map.entry("__MACOSX/Steuer/._Bescheid.txt", text("Zusatz")),
                Map.entry("Steuer/Thumbs.db", text("Vorschau")),
                Map.entry("Steuer/leer.txt", new byte[0]),
                Map.entry("Steuer/Alt.zip", zip(Map.entry("innen.txt", text("innen")))),
                Map.entry("Notiz.txt", text("Notiz")));
        UUID id = lade(erika, "Unterlagen.ZIP", archiv);

        Hochladestand stand = warteAufEnde(erika);
        assertThat(stand.neu()).isEqualTo(2);
        assertThat(stand.schonDa()).isOne();
        assertThat(stand.hilfsdateien()).isEqualTo(2);
        assertThat(gruende(stand))
                .containsExactly(
                        "Steuer/leer.txt: hochladen.problem.leer", "Steuer/Alt.zip: hochladen.problem.archivImArchiv");
        assertThat(dokumente(erika).stream().map(this::titel)).containsExactlyInAnyOrder("Bescheid für 2024", "Notiz");
        assertThat(imLager()).isEmpty();

        // Das Backend endete kurz vor dem Schluss: Der zweite Durchgang ändert nichts.
        Zugriff.alsDienst(() -> {
            jdbc.sql("delete from hochladung_datei where hochladung_id = ? and nr = 8")
                    .param(id)
                    .update();
            jdbc.sql("update hochladung set zustand = 'vollstaendig' where id = ?")
                    .param(id)
                    .update();
            lager.schreibe(id.toString(), 0, archiv);
            aufnahme.fuehreAus(new Auftrag(
                            UUID.randomUUID(), Hochladungsaufnahme.NAME, Map.of("hochladung", id.toString()), 2))
                    .speichere();
            return null;
        });
        assertThat(stand(erika).neu()).isOne();
        assertThat(stand(erika).schonDa()).isEqualTo(2);
        assertThat(dokumente(erika)).hasSize(2);
    }

    @Test
    void namenAusAltenWindowsProgrammenStimmen() throws Exception {
        var ziel = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(ziel, Charset.forName("IBM850"))) {
            zip.putNextEntry(new ZipEntry("Müllgebühr.txt"));
            zip.write(text("Müll"));
        }
        lade(erika, "alt.zip", ziel.toByteArray());

        warteAufEnde(erika);
        assertThat(titel(dokumente(erika).getFirst())).isEqualTo("Müllgebühr");
    }

    @Test
    void einArchivKannDieAblageNichtVerlassen() throws Exception {
        List<String> namen = List.of(
                "../../ausbruch.txt",
                "../../../../../../../../tmp/wuehlmaus-ausbruch.txt",
                "/tmp/wuehlmaus-ausbruch-absolut.txt",
                "..\\..\\ausbruch-windows.txt",
                "C:\\ausbruch-laufwerk.txt",
                "ordner/../../../ausbruch-mitte.txt",
                "a\u0000/../../ausbruch-null.txt",
                "..");
        @SuppressWarnings("unchecked")
        Map.Entry<String, byte[]>[] eintraege =
                namen.stream().map(name -> Map.entry(name, text(name))).toArray(Map.Entry[]::new);
        List<Path> vorher = ausserhalb();
        lade(erika, "../../boese.zip", zip(eintraege));

        Hochladestand stand = warteAufEnde(erika);
        assertThat(stand).isEqualTo(new Hochladestand(0, 0, namen.size(), 0, 0, 0, List.of()));
        assertThat(ausserhalb()).isEqualTo(vorher);
        assertThat(Files.list(Path.of("/tmp")).map(Path::toString)).noneMatch(pfad -> pfad.contains("ausbruch"));
        assertThat(dateien(erika))
                .hasSize(namen.size())
                .allSatisfy(datei -> assertThat(datei.getParent()).isEqualTo(ablage.resolve("Intern")));
    }

    @Test
    void einArchivKannDenSpeicherNichtFuellen() throws Exception {
        // 200 MB Nullen, gepackt rund 200 KB
        byte[] bombe = zip(Map.entry("harmlos.txt", text("harmlos")), Map.entry("null.bin", new byte[200 << 20]));
        assertThat(bombe.length).isLessThan(1 << 20);
        // Das Archiv behauptet, darin sei fast nichts.
        byte[] gelogen = bombe.clone();
        ersetzeGroesse(gelogen, 200 << 20, 10);
        // Auch ein Ordner kann Inhalt haben.
        byte[] ordner = zip(Map.entry("harmlos.txt", text("harmlos")), Map.entry("ordner/", new byte[200 << 20]));
        var viele = new ArrayList<Map.Entry<String, byte[]>>();
        for (int i = 0; i < 51; i++) {
            viele.add(Map.entry(i + ".txt", text("viele " + i)));
        }
        @SuppressWarnings("unchecked")
        byte[] zuViele = zip(viele.toArray(Map.Entry[]::new));

        lade(erika, "1.zip", bombe);
        lade(erika, "2.zip", gelogen);
        lade(erika, "3.zip", ordner);
        lade(erika, "4.zip", zuViele);

        Hochladestand stand = warteAufEnde(erika);
        assertThat(gruende(stand))
                .containsExactly(
                        "1.zip: hochladen.problem.archivZuGross",
                        "2.zip: hochladen.problem.archivZuGross",
                        "3.zip: hochladen.problem.archivZuGross",
                        "4.zip: hochladen.problem.archivZuGross");
        assertThat(dokumente(erika)).isEmpty();
        assertThat(imLager()).isEmpty();
    }

    @Test
    void ausEinemKaputtenArchivEntstehtNichtsHalbes() throws Exception {
        byte[] heil = zip(Map.entry("eins.txt", text("eins")), Map.entry("zwei.bin", zufall(100_000)));
        byte[] falscheSumme = heil.clone();
        falscheSumme[heil.length / 2] ^= 1;
        byte[] geschuetzt = heil.clone();
        geschuetzt[6] |= 1;
        lade(erika, "1.zip", Arrays.copyOf(heil, heil.length / 2));
        lade(erika, "2.zip", falscheSumme);
        lade(erika, "3.zip", geschuetzt);
        lade(erika, "4.zip", text("kein Archiv"));
        lade(erika, "5.zip", zip(Map.entry("nur ein Ordner/", new byte[0])));

        Hochladestand stand = warteAufEnde(erika);
        assertThat(gruende(stand))
                .containsExactly(
                        "1.zip: hochladen.problem.archivUnlesbar",
                        "2.zip: hochladen.problem.archivUnlesbar",
                        "3.zip: hochladen.problem.archivGeschuetzt",
                        "4.zip: hochladen.problem.archivUnlesbar",
                        "5.zip: hochladen.problem.archivUnlesbar");
        assertThat(dokumente(erika)).isEmpty();
        assertThat(imLager()).isEmpty();
    }

    @Test
    void ohnePlatzOderAbgeschaltetBeginntNichts() throws Exception {
        var knapp = new Hochladungen(
                jdbc, transaktion, lager, auftraege, DataSize.ofMegabytes(20), DataSize.ofTerabytes(1_000_000));
        assertThatThrownBy(() -> knapp.beginne(erika, stapel, "a.txt", "a", 5))
                .isInstanceOfSatisfying(
                        Abgelehnt.class,
                        e -> assertThat(e.text().schluessel()).isEqualTo("hochladen.fehler.keinPlatz"));

        lade(erika, "vorher.txt", text("vorher"));
        warteAufEnde(erika);
        schalte(false);
        try {
            beginne(erika, "abgeschaltet.txt", 5, 409);
        } finally {
            schalte(true);
        }
    }

    @Test
    void wasNiemandFortsetztVerschwindet() throws Exception {
        Hochladebeginn alt = beginne(erika, "alt.txt", 100);
        sende(erika, alt.id(), 0, new byte[50]);
        Hochladebeginn neu = beginne(erika, "neu.txt", 100);
        sende(erika, neu.id(), 0, new byte[50]);
        Zugriff.alsDienst(() -> {
            jdbc.sql("update hochladung set geaendert_am = now() - interval '4 days' where id = ?")
                    .param(alt.id())
                    .update();
            for (Hochladebeginn beginn : List.of(alt, neu)) {
                Files.setLastModifiedTime(
                        lager.datei(beginn.id().toString()),
                        java.nio.file.attribute.FileTime.from(
                                java.time.Instant.now().minus(Duration.ofDays(4))));
            }
            ende.fuehreAus(new Auftrag(UUID.randomUUID(), Hochladungsende.NAME, Map.of(), 1))
                    .speichere();
            return null;
        });

        assertThat(imLager())
                .contains(neu.id().toString())
                .doesNotContain(alt.id().toString());
        sende(erika, alt.id(), 50, new byte[50], 404);
    }

    private void schalte(boolean aktiv) {
        Zugriff.alsDienst(() -> jdbc.sql("update quelle set aktiv = ? where art = 'hochgeladen'")
                .param(aktiv)
                .update());
    }

    private byte[] text(String inhalt) {
        return (inhalt + " " + marke).getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] zufall(int laenge) {
        byte[] inhalt = new byte[laenge];
        new Random(1).nextBytes(inhalt);
        return inhalt;
    }

    @SafeVarargs
    private static byte[] zip(Map.Entry<String, byte[]>... eintraege) throws IOException {
        var ziel = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(ziel)) {
            for (var eintrag : eintraege) {
                zip.putNextEntry(new ZipEntry(eintrag.getKey()));
                zip.write(eintrag.getValue());
            }
        }
        return ziel.toByteArray();
    }

    /** Ändert die Größe überall, wo das Archiv sie nennt. */
    private static void ersetzeGroesse(byte[] archiv, int bisher, int neu) {
        var daten = ByteBuffer.wrap(archiv).order(ByteOrder.LITTLE_ENDIAN);
        int ersetzt = 0;
        for (int i = 0; i <= archiv.length - 4; i++) {
            if (daten.getInt(i) == bisher) {
                daten.putInt(i, neu);
                ersetzt++;
            }
        }
        assertThat(ersetzt).isPositive();
    }

    private UUID lade(UUID person, String name, byte[] inhalt) throws Exception {
        UUID id = beginne(person, name, inhalt.length).id();
        assertThat(sende(person, id, 0, inhalt).empfangen()).isEqualTo(inhalt.length);
        return id;
    }

    private Hochladebeginn beginne(UUID person, String name, long groesse) throws Exception {
        return json.readValue(beginne(person, name, groesse, 200), Hochladebeginn.class);
    }

    private String beginne(UUID person, String name, long groesse, int status) throws Exception {
        return antwort(
                person,
                post("/api/hochladungen")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new NeueHochladung(stapel, name, marke + name, groesse))),
                status);
    }

    private Hochladefortschritt sende(UUID person, UUID id, long ab, byte[] stueck) throws Exception {
        return json.readValue(sende(person, id, ab, stueck, 200), Hochladefortschritt.class);
    }

    private String sende(UUID person, UUID id, long ab, byte[] stueck, int status) throws Exception {
        return antwort(
                person,
                put("/api/hochladungen/" + id + "/inhalt?ab=" + ab)
                        .contentType(MediaType.APPLICATION_OCTET_STREAM)
                        .content(stueck),
                status);
    }

    private Hochladestand stand(UUID person) throws Exception {
        return json.readValue(antwort(person, get("/api/hochladungen/stapel/" + stapel), 200), Hochladestand.class);
    }

    private String antwort(UUID person, MockHttpServletRequestBuilder anfrage, int status) throws Exception {
        return mockMvc.perform(anfrage.with(angemeldet(person, Rolle.NUTZER)).with(csrf()))
                .andExpect(status().is(status))
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
    }

    private Hochladestand warteAufEnde(UUID person) {
        return await().atMost(Duration.ofSeconds(60))
                .until(() -> stand(person), stand -> stand.offen() + stand.inArbeit() == 0);
    }

    private static List<String> gruende(Hochladestand stand) {
        return stand.probleme().stream()
                .map((Hochladeproblem problem) ->
                        problem.name() + ": " + problem.grund().schluessel())
                .toList();
    }

    private List<UUID> dokumente(UUID person) {
        return Zugriff.alsDienst(() -> jdbc.sql("select id from dokument where eingeliefert_von = ? order by id")
                .param(person)
                .query(UUID.class)
                .list());
    }

    private List<String> alsDienst(String abfrage, Object wert) {
        return Zugriff.alsDienst(
                () -> jdbc.sql(abfrage).param(wert).query(String.class).list());
    }

    private String titel(UUID dokument) {
        return alsDienst("select titel from dokument where id = ?", dokument).getFirst();
    }

    private List<UUID> sichtbarFuer(UUID dokument) {
        return Zugriff.alsDienst(() -> jdbc.sql("select person_id from dokument_sichtbar where dokument_id = ?")
                .param(dokument)
                .query(UUID.class)
                .list());
    }

    private List<Path> dateien(UUID person) {
        return alsDienst(
                        "select f.pfad from datei f join dokument d on d.id = f.dokument_id where d.eingeliefert_von = ?",
                        person)
                .stream()
                .map(ablage::resolve)
                .toList();
    }

    /** Was von diesem Test in der Ablage liegt, nicht nur in der Datenbank. */
    private List<String> inhalte() throws IOException {
        try (Stream<Path> dateien = Files.walk(ablage)) {
            return dateien.filter(Files::isRegularFile)
                    .map(datei -> {
                        try {
                            return Files.readString(datei, StandardCharsets.ISO_8859_1);
                        } catch (IOException e) {
                            throw new java.io.UncheckedIOException(e);
                        }
                    })
                    .filter(inhalt -> inhalt.contains(marke))
                    .toList();
        }
    }

    private static List<Path> ausserhalb() throws IOException {
        try (Stream<Path> dateien = Files.walk(oben)) {
            return dateien.filter(pfad -> !pfad.startsWith(ablage)).sorted().toList();
        }
    }

    /** Dateien, an denen gerade jemand arbeitet. */
    private static List<String> imLager() throws IOException {
        Path ordner = ablage.resolve(".wuehlmaus-zwischenlager");
        if (!Files.exists(ordner)) {
            return List.of();
        }
        try (Stream<Path> dateien = Files.list(ordner)) {
            return dateien.map(datei -> datei.getFileName().toString()).toList();
        }
    }
}
