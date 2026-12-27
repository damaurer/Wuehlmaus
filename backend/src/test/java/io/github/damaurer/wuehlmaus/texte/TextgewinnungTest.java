package io.github.damaurer.wuehlmaus.texte;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.ablage.Pruefsumme;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.testsatz.Testsatz;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/** Vom Ordner bis zum Text in der Datenbank. */
@SpringBootTest(
        properties = {
            "wuehlmaus.bestand.takt=100ms",
            "wuehlmaus.bestand.durchsicht=500ms",
            "wuehlmaus.bestand.ruhe=200ms",
            // Hier soll auch Beschädigtes gleich ankommen.
            "wuehlmaus.bestand.unvollstaendig=0s",
            "wuehlmaus.auftraege.nachfrage=50ms"
        })
@Import(Datenbankcontainer.class)
class TextgewinnungTest {

    @TempDir
    private static Path bestand;

    @DynamicPropertySource
    static void ordner(DynamicPropertyRegistry angaben) {
        angaben.add("wuehlmaus.bestand.ordner", bestand::toString);
    }

    @BeforeAll
    static void legeEtwasHinein() throws IOException {
        Files.writeString(bestand.resolve("immer da.txt"), "immer da");
    }

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private Textgewinnung textgewinnung;

    @Autowired
    private Texte texte;

    @Autowired
    private TransactionTemplate transaktion;

    @BeforeEach
    void legeVerwalterAn() {
        Zugriff.alsDienst(() -> jdbc.sql("""
                        insert into person (anmeldename, name, passwort_hash, rolle)
                        values ('erika', 'Erika', 'hash', 'verwalter') on conflict do nothing
                        """).update());
    }

    @Test
    void unlesbareDateienHaltenDieUebrigenNichtAuf() throws Exception {
        List<String> namen = List.of("kaputt.pdf", "kaputt.docx", "geschuetzt.pdf", "geschuetzt.docx", "brief.pdf");
        for (String name : namen) {
            Files.copy(DateileserTest.datei(name), bestand.resolve(name));
        }

        warteBis(() ->
                assertThat(namen).allSatisfy(name -> assertThat(ergebnis(name)).isNotNull()));

        assertThat(namen.stream().map(this::ergebnis))
                .containsExactly("beschaedigt", "beschaedigt", "passwort", "passwort", "gelesen");
        assertThat(texte("brief.pdf")).hasSize(2).first().asString().contains("Gebührenbescheid für Grundstück");
        assertThat(werte("select encode(v.jpeg, 'hex') from vorschau v join datei using (dokument_id)", "brief.pdf"))
                .singleElement()
                .asString()
                .startsWith("ffd8");
        assertThat(texte("kaputt.pdf")).isEmpty();
        assertThat(Zugriff.alsDienst(() -> jdbc.sql("select count(*) from auftrag where letzter_fehler is not null")
                        .query(Long.class)
                        .single()))
                .isZero();
    }

    @Test
    @ExtendWith(MitProgrammen.class)
    void erkenntDenTextVonScansUndFotos() throws Exception {
        Path scan = Testsatz.schreibe(Testsatz.dokument("kassenbon-baumarkt"), bestand);
        Path foto = Testsatz.schreibe(Testsatz.dokument("kassenbon-supermarkt-1"), bestand);
        String schlechtes = scan.getFileName().toString();
        String gutes = foto.getFileName().toString();

        warteBis(() -> assertThat(List.of(schlechtes, gutes))
                .allSatisfy(
                        name -> assertThat(werte("select gewinnung from seite join datei using (dokument_id)", name))
                                .containsExactly("texterkennung")));

        assertThat(texte(schlechtes)).singleElement().asString().contains("Baumarkt", "61,42");
        String unsicher = "select unsicher::text from seite join datei using (dokument_id)";
        assertThat(werte(unsicher, schlechtes)).containsExactly("true");
        assertThat(werte(unsicher, gutes)).containsExactly("false");
        assertThat(werte("select guete::text from seite join datei using (dokument_id)", gutes))
                .singleElement()
                .satisfies(guete -> assertThat(Integer.parseInt(guete)).isBetween(Erkennung.GUETE_MINDESTENS, 100));
        assertThat(werte("select 'x' from vorschau join datei using (dokument_id)", gutes))
                .hasSize(1);
        // Aus den Lagen ergibt sich Wort für Wort wieder der Text.
        String ausLagen = """
                select string_agg(substr(text, (w->>0)::int + 1, (w->>1)::int - (w->>0)::int), ' ' order by nr)
                  from (select text, w, n as nr, dokument_id from seite, jsonb_array_elements(woerter)
                               with ordinality as l(w, n)) s join datei using (dokument_id)
                """;
        assertThat(werte(ausLagen, schlechtes))
                .containsExactly(texte(schlechtes).getFirst().replaceAll("\\s+", " "));
    }

    /** Ein anderes Programm hat den Text schon erkannt und unsichtbar über das Bild gelegt. */
    @Test
    void merktSichTextAusEinemScanner() throws Exception {
        try (PDDocument pdf = new PDDocument()) {
            PDPage seite = new PDPage();
            pdf.addPage(seite);
            try (var inhalt = new PDPageContentStream(pdf, seite)) {
                inhalt.beginText();
                inhalt.setRenderingMode(RenderingMode.NEITHER);
                inhalt.setFont(new PDType1Font(FontName.HELVETICA), 12);
                inhalt.newLineAtOffset(50, 700);
                inhalt.showText("Wir bestaetigen den Eingang Ihrer Rechnung vom Montag.");
                inhalt.endText();
            }
            pdf.save(bestand.resolve("vom scanner.pdf").toFile());
        }
        String angaben =
                "select gewinnung || ' ' || jsonb_array_length(woerter) from seite join datei using (dokument_id)";
        warteBis(() -> assertThat(werte(angaben, "vom scanner.pdf")).containsExactly("textebene_scan 8"));
    }

    /** Während der Texterkennung kann die Datei neuen Inhalt bekommen und schon neu gelesen sein. */
    @Test
    void erkannterTextGiltNurFuerDenselbenInhalt() throws Exception {
        Files.writeString(bestand.resolve("tausch.txt"), "neuer Inhalt");
        warteBis(() -> assertThat(texte("tausch.txt")).containsExactly("neuer Inhalt"));
        UUID dokument = UUID.fromString(
                werte("select dokument_id::text from datei", "tausch.txt").getFirst());
        Zugriff.alsDienst(() -> jdbc.sql("insert into seite (dokument_id, nr, text) values (?, 2, '')")
                .param(dokument)
                .update());
        var erkannt = Map.of(2, new Erkennung("vom alten Inhalt", 90, 0, List.of()));

        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            texte.speichereErkannte(dokument, new Pruefsumme("00".repeat(32)), erkannt);
            return true;
        }));

        assertThat(texte("tausch.txt")).containsExactly("neuer Inhalt", "");
        assertThat(Zugriff.alsDienst(() -> texte.wartendeSeiten(dokument))).containsExactly(2);
    }

    @Test
    void neuerInhaltErsetztDenTextUndDerInhaltBestimmtDasFormat() throws Exception {
        Path datei = bestand.resolve("Notiz.pdf");
        Files.writeString(datei, "Erste Fassung für Öl");
        warteBis(() -> assertThat(texte("Notiz.pdf")).containsExactly("Erste Fassung für Öl"));
        assertThat(werte("select mime from datei", "Notiz.pdf")).containsExactly("text/plain");

        Files.copy(DateileserTest.datei("kaputt.docx"), datei, StandardCopyOption.REPLACE_EXISTING);

        warteBis(() -> assertThat(ergebnis("Notiz.pdf")).isEqualTo("beschaedigt"));
        assertThat(texte("Notiz.pdf")).isEmpty();
    }

    @Test
    void einVeraltetesErgebnisWirdVerworfen() throws Exception {
        Files.writeString(bestand.resolve("stand.txt"), "aktueller Stand");
        warteBis(() -> assertThat(texte("stand.txt")).containsExactly("aktueller Stand"));
        UUID dokument = UUID.fromString(
                werte("select dokument_id::text from datei", "stand.txt").getFirst());
        Zugriff.alsDienst(() -> jdbc.sql("delete from textstand where dokument_id = ?")
                .param(dokument)
                .update());

        Zugriff.alsDienst(() -> {
            var abschluss = textgewinnung.fuehreAus(
                    new Auftrag(UUID.randomUUID(), Textgewinnung.NAME, Map.of("dokument", dokument.toString()), 1));
            jdbc.sql("update datei set sha256 = sha256('anders') where dokument_id = ?")
                    .param(dokument)
                    .update();
            transaktion.executeWithoutResult(status -> abschluss.speichere());
            return null;
        });

        assertThat(ergebnis("stand.txt")).isNull();
    }

    /** Fehlt die Datei nur kurz, darf ihr Text nicht für immer fehlen. */
    @Test
    void fehltDieDateiWirdSieVermisstUndSpaeterGelesen() throws Exception {
        Path datei = Files.writeString(bestand.resolve("weg.txt"), "bald wieder da");
        warteBis(() -> assertThat(texte("weg.txt")).hasSize(1));
        String dokument =
                werte("select dokument_id::text from datei", "weg.txt").getFirst();
        Path anderswo = bestand.resolveSibling("weg-" + UUID.randomUUID());
        Files.move(datei, anderswo);
        Zugriff.alsDienst(() -> {
            jdbc.sql("delete from textstand where dokument_id = ?::uuid")
                    .param(dokument)
                    .update();
            jdbc.sql("delete from seite where dokument_id = ?::uuid")
                    .param(dokument)
                    .update();
            return textgewinnung.fuehreAus(
                    new Auftrag(UUID.randomUUID(), Textgewinnung.NAME, Map.of("dokument", dokument), 1));
        });
        assertThat(werte("select 'x' from datei where vermisst_seit is not null", "weg.txt"))
                .hasSize(1);

        Files.move(anderswo, datei);

        warteBis(() -> assertThat(texte("weg.txt")).containsExactly("bald wieder da"));
    }

    private String ergebnis(String pfad) {
        return werte("select ergebnis from textstand join datei using (dokument_id)", pfad).stream()
                .findFirst()
                .orElse(null);
    }

    private List<String> texte(String pfad) {
        return Zugriff.alsDienst(
                () -> jdbc.sql("select text from seite join datei using (dokument_id) where pfad = ? order by nr")
                        .param(pfad)
                        .query(String.class)
                        .list());
    }

    private List<String> werte(String abfrage, String pfad) {
        String bedingung = abfrage.contains(" where ") ? " and pfad = ?" : " where pfad = ?";
        return Zugriff.alsDienst(() ->
                jdbc.sql(abfrage + bedingung).param(pfad).query(String.class).list());
    }

    private interface Pruefung {
        void pruefe();
    }

    private static void warteBis(Pruefung pruefung) throws InterruptedException {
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
