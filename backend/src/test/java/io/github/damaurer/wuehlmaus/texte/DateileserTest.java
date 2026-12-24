package io.github.damaurer.wuehlmaus.texte;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.texte.Erkennung.Wortlage;
import io.github.damaurer.wuehlmaus.texte.Lesung.Ergebnis;
import io.github.damaurer.wuehlmaus.texte.Lesung.Gewinnung;
import io.github.damaurer.wuehlmaus.texte.Lesung.Seite;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.pdmodel.interactive.form.PDTextField;
import org.apache.pdfbox.util.Matrix;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Die Dateien in {@code resources/dokumente} stammen aus LibreOffice, ihr Inhalt ist erfunden. */
class DateileserTest {

    private static final PDFont SCHRIFT = new PDType1Font(FontName.HELVETICA);
    private static final Dateileser LESER = new Dateileser();

    @TempDir
    private Path ordner;

    @ParameterizedTest
    @CsvSource({
        "brief.pdf, application/pdf",
        "brief.docx, application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "brief.doc, application/msword",
        "brief.odt, application/vnd.oasis.opendocument.text",
        "brief.rtf, application/rtf",
        "brief.html, text/html"
    })
    void liestBriefeMitUmlauten(String name, String mime) {
        Lesung lesung = lies(name);

        assertThat(lesung.ergebnis()).isEqualTo(Ergebnis.GELESEN);
        assertThat(lesung.mime()).isEqualTo(mime);
        assertThat(lesung.unvollstaendig()).isFalse();
        assertThat(alles(lesung))
                .contains("Gebührenbescheid für Grundstück")
                .contains("Sehr geehrte Frau Müßig, die Höhe der Gebühr beträgt 1.234,56 €.")
                .contains("Übergrößen: Öl, Ärger, Straße.")
                .containsPattern("Straßenreinigung\\s+80,50")
                .contains("Zweite Seite mit Rechtsbehelfsbelehrung.");
    }

    @Test
    void pdfHatEchteSeitenUndEinVorschaubild() throws IOException {
        Lesung lesung = lies("brief.pdf");

        assertThat(lesung.seiten()).extracting(Seite::gewinnung).containsOnly(Gewinnung.TEXTEBENE);
        assertThat(lesung.seiten()).hasSize(2);
        assertThat(lesung.seiten().get(1).text()).isEqualTo("Zweite Seite mit Rechtsbehelfsbelehrung.");
        BufferedImage bild = ImageIO.read(new ByteArrayInputStream(lesung.vorschau()));
        assertThat(bild.getHeight()).isBetween(799, 801);
        assertThat(dunkle(bild)).isPositive();
    }

    /** Querformat aus Scannern und Druckprogrammen ist oft eine gedrehte Seite mit gedrehter Schrift. */
    @ParameterizedTest
    @CsvSource({"0, 1000, 5000", "90, 5000, 1000", "180, 9000, 5000", "270, 5000, 9000"})
    void weissWoJedesWortAufDerSeiteSteht(int drehung, int links, int grundlinie) throws IOException {
        Lesung lesung = pdf(pdf -> {
            PDPage seite = new PDPage(new PDRectangle(1000, 1000));
            seite.setRotation(drehung);
            pdf.addPage(seite);
            try (var inhalt = new PDPageContentStream(pdf, seite)) {
                inhalt.beginText();
                inhalt.setFont(SCHRIFT, 20);
                inhalt.setTextMatrix(Matrix.getRotateInstance(Math.toRadians(drehung), 100, 500));
                inhalt.showText("Kunde 4711");
                inhalt.endText();
            }
        });

        Seite seite = lesung.seiten().getFirst();
        assertThat(seite.woerter())
                .extracting(wort -> seite.text().substring(wort.anfang(), wort.ende()))
                .containsExactly("Kunde", "4711");
        Wortlage erstes = seite.woerter().getFirst();
        Wortlage zweites = seite.woerter().getLast();
        assertThat(erstes.links()).isEqualTo(links);
        assertThat(erstes.rechts()).isBetween(links + 500, links + 620);
        assertThat(erstes.oben()).isEqualTo(grundlinie - 160);
        assertThat(erstes.unten()).isEqualTo(grundlinie + 44);
        assertThat(zweites.links()).isBetween(erstes.rechts() + 50, erstes.rechts() + 60);
        assertThat(zweites.oben()).isEqualTo(erstes.oben());
    }

    @Test
    void fastJedesWortEinesPdfHatEineLage() {
        for (Seite seite : lies("brief.pdf").seiten()) {
            List<String> woerter = List.of(seite.text().split("\\s+"));

            assertThat(seite.woerter())
                    .extracting(wort -> seite.text().substring(wort.anfang(), wort.ende()))
                    .containsExactlyElementsOf(woerter);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"tabelle.xlsx", "tabelle.xls", "tabelle.ods", "tabelle.csv"})
    void liestTabellen(String name) {
        assertThat(alles(lies(name))).containsPattern("Müll[\\s;]+12,50").containsPattern("Öl[\\s;]+99,10");
    }

    @Test
    void jedeFolieIstEineSeite() {
        assertThat(lies("folien.pptx").seiten())
                .containsExactly(
                        new Seite("Folie eins für Öl", Gewinnung.STRUKTUR),
                        new Seite("Folie zwei", Gewinnung.STRUKTUR));
        assertThat(alles(lies("folien.odp"))).contains("Folie eins für Öl", "Folie zwei");
    }

    @Test
    void erkenntDieZeichenAlterWindowsTexte() {
        assertThat(alles(lies("windows.txt"))).contains("Frau Müller", "Größe, Straße, Äpfel");
    }

    @Test
    void liestEMailsMitKopfUndAnhaengen() {
        Lesung lesung = lies("mail.eml");

        assertThat(lesung.unvollstaendig()).isFalse();
        assertThat(lesung.seiten().getFirst().text())
                .startsWith("Betreff: Rechnung für März\nVon: a@example.org\nAn: b@example.org\nDatum: 2026-03-02")
                .contains("anbei die Rechnung. Schöne Grüße")
                .doesNotContain("Gebührenbescheid");
        assertThat(lesung.seiten()).hasSize(4);
        assertThat(lesung.seiten().get(1).text())
                .startsWith("Anhang: Anhang brief.pdf\n\nGebührenbescheid für Grundstück");
        assertThat(lesung.seiten().get(2).text()).isEqualTo("Zweite Seite mit Rechtsbehelfsbelehrung.");
        assertThat(lesung.seiten().get(3).text()).startsWith("Anhang: Anhang brief.docx");
    }

    @Test
    void einUnlesbarerAnhangHaeltDieEMailNichtAuf() throws IOException {
        String mail = """
                From: a@example.org
                Subject: Zwei Dateien
                MIME-Version: 1.0
                Content-Type: multipart/mixed; boundary=grenze

                --grenze
                Content-Type: text/plain; charset=utf-8

                Schöne Grüße
                --grenze
                Content-Type: application/pdf; name=kaputt.pdf
                Content-Disposition: attachment; filename=kaputt.pdf

                %PDF-1.7 Mehr kam nicht an
                --grenze--
                """;
        Lesung lesung = LESER.lies(Files.writeString(ordner.resolve("mail.eml"), mail), "mail.eml");

        assertThat(lesung.ergebnis()).isEqualTo(Ergebnis.GELESEN);
        assertThat(lesung.unvollstaendig()).isTrue();
        assertThat(alles(lesung)).contains("Zwei Dateien", "Schöne Grüße");
    }

    @ParameterizedTest
    @ValueSource(strings = {"geschuetzt.pdf", "geschuetzt.docx", "geschuetzt.doc", "geschuetzt.odt"})
    void meldetDateienMitPasswort(String name) {
        assertThat(lies(name).ergebnis()).isEqualTo(Ergebnis.PASSWORT);
    }

    @ParameterizedTest
    @ValueSource(strings = {"kaputt.pdf", "kaputt.docx"})
    void meldetBeschaedigteDateien(String name) {
        Lesung lesung = lies(name);

        assertThat(lesung.ergebnis()).isEqualTo(Ergebnis.BESCHAEDIGT);
        assertThat(lesung.seiten()).isEmpty();
    }

    @Test
    void meldetFormateOhneText() throws IOException {
        Path datei = Files.write(ordner.resolve("daten"), new byte[] {0, 1, 2, 3, (byte) 0xfe, 0, 7});

        assertThat(LESER.lies(datei, "daten.bin").ergebnis()).isEqualTo(Ergebnis.UNBEKANNT);
    }

    @Test
    void bilderWartenAufDieTexterkennung() throws IOException {
        Path datei = ordner.resolve("scan");
        ImageIO.write(new BufferedImage(20, 20, BufferedImage.TYPE_INT_RGB), "png", datei.toFile());

        Lesung lesung = LESER.lies(datei, "scan.jpg");

        assertThat(lesung.mime()).isEqualTo("image/png");
        assertThat(lesung.seiten()).containsExactly(Seite.BILD);
        assertThat(ImageIO.read(new ByteArrayInputStream(lesung.vorschau())).getWidth())
                .isEqualTo(20);
    }

    @Test
    void unterscheidetGescannteVonEchtenPdfSeiten() throws IOException {
        Lesung lesung = pdf(pdf -> {
            schreibe(pdf, seite(pdf), "Echter Text");
            zeichneScan(pdf, seite(pdf));
            PDPage mitFusszeile = seite(pdf);
            zeichneScan(pdf, mitFusszeile);
            schreibe(pdf, mitFusszeile, "Mit einer Scan-App erstellt");
            seite(pdf);
            PDPage nachgezeichnet = seite(pdf);
            try (var inhalt = new PDPageContentStream(pdf, nachgezeichnet)) {
                inhalt.addRect(100, 100, 50, 5);
                inhalt.fill();
            }
        });

        assertThat(lesung.seiten())
                .as("Text, Scan, Scan mit Fußzeile, leer, Schrift nur als Umriss")
                .extracting(seite -> new Seite(seite.text(), seite.gewinnung()))
                .containsExactly(
                        new Seite("Echter Text", Gewinnung.TEXTEBENE),
                        Seite.BILD,
                        Seite.BILD,
                        new Seite("", Gewinnung.TEXTEBENE),
                        Seite.BILD);
    }

    /** Scanner und Apps legen den erkannten Text unsichtbar über das Bild. Er kann falsch sein. */
    @Test
    void erkenntTextDenEinScannerAbgelesenHat() throws IOException {
        String text = "Sehr geehrte Damen und Herren, wir bestaetigen den Eingang Ihrer Rechnung. ".repeat(4);
        Lesung lesung = pdf(pdf -> {
            PDPage seite = seite(pdf);
            zeichneScan(pdf, seite);
            try (var inhalt = new PDPageContentStream(pdf, seite, PDPageContentStream.AppendMode.APPEND, true, true)) {
                inhalt.beginText();
                inhalt.setRenderingMode(RenderingMode.NEITHER);
                inhalt.setFont(SCHRIFT, 4);
                inhalt.newLineAtOffset(10, 700);
                inhalt.showText(text);
                inhalt.endText();
            }
        });
        assertThat(lesung.seiten()).extracting(Seite::gewinnung).containsExactly(Gewinnung.TEXTEBENE_SCAN);
        assertThat(lesung.seiten().getFirst().text()).isEqualTo(text.strip());
        assertThat(lesung.seiten().getFirst().woerter()).isNotEmpty();
    }

    /** So sieht es aus, wenn ein Programm die Schrift mit falscher Zuordnung speichert. */
    @Test
    void verwirftTextMitVertauschtenBuchstaben() throws IOException {
        String satz = "Sehr geehrte Damen und Herren, hiermit bestaetigen wir den Eingang Ihrer Rechnung vom Montag. ";
        String vertauscht = satz.repeat(3)
                .codePoints()
                .map(z -> Character.isLetter(z) ? z + 3 : z)
                .filter(z -> z < 127)
                .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append)
                .toString();

        assertThat(pdf(pdf -> schreibe(pdf, seite(pdf), satz.repeat(3))).seiten())
                .extracting(Seite::gewinnung)
                .containsExactly(Gewinnung.TEXTEBENE);
        assertThat(pdf(pdf -> schreibe(pdf, seite(pdf), vertauscht)).seiten()).containsExactly(Seite.BILD);
    }

    @Test
    void liestAusgefuellteFormularfelder() throws IOException {
        Lesung lesung = pdf(pdf -> {
            PDPage seite = seite(pdf);
            schreibe(pdf, seite, "Name:");
            PDAcroForm formular = new PDAcroForm(pdf);
            pdf.getDocumentCatalog().setAcroForm(formular);
            PDResources schriften = new PDResources();
            schriften.put(COSName.getPDFName("Helv"), SCHRIFT);
            formular.setDefaultResources(schriften);
            PDTextField feld = new PDTextField(formular);
            feld.setPartialName("name");
            feld.setDefaultAppearance("/Helv 12 Tf 0 g");
            formular.getFields().add(feld);
            feld.getWidgets().getFirst().setRectangle(new PDRectangle(100, 600, 200, 20));
            feld.getWidgets().getFirst().setPage(seite);
            seite.getAnnotations().add(feld.getWidgets().getFirst());
            feld.setValue("Erika Müßig");
        });

        assertThat(alles(lesung)).contains("Name:", "Erika Müßig");
    }

    @Test
    void liestVerschachtelteAnhaengeNurBisZurGrenze() throws IOException {
        String mail = "Subject: Ebene 0\nContent-Type: text/plain\n\nInnen\n";
        for (int i = 1; i <= 8; i++) {
            mail = "Subject: Ebene " + i + "\nMIME-Version: 1.0\nContent-Type: multipart/mixed; boundary=g" + i
                    + "\n\n--g" + i + "\nContent-Type: text/plain\n\nText " + i + "\n--g" + i
                    + "\nContent-Type: message/rfc822\nContent-Disposition: attachment; filename=e" + i + ".eml\n\n"
                    + mail + "\n--g" + i + "--\n";
        }
        Lesung lesung =
                LESER.lies(Files.writeString(ordner.resolve("tief.eml"), "From: a@example.org\n" + mail), "a.eml");

        assertThat(lesung.ergebnis()).isEqualTo(Ergebnis.GELESEN);
        assertThat(lesung.unvollstaendig()).isTrue();
        assertThat(alles(lesung)).contains("Text 8").doesNotContain("Innen");
    }

    /** Wenige Kilobyte, die sich zu Hunderten Megabyte entpacken. */
    @Test
    void entpacktKeineBomben() throws IOException {
        Path datei = ordner.resolve("bombe.odt");
        try (var zip = new ZipOutputStream(Files.newOutputStream(datei))) {
            zip.putNextEntry(new ZipEntry("mimetype"));
            zip.write("application/vnd.oasis.opendocument.text".getBytes());
            zip.putNextEntry(new ZipEntry("content.xml"));
            zip.write(("<office:document-content xmlns:office=\"urn:oasis:names:tc:opendocument:xmlns:office:1.0\""
                            + " xmlns:text=\"urn:oasis:names:tc:opendocument:xmlns:text:1.0\"><office:body><office:text>"
                            + "<text:p>")
                    .getBytes());
            byte[] schub = " ".repeat(1 << 20).getBytes();
            for (int i = 0; i < 200; i++) {
                zip.write(schub);
            }
            zip.write("</text:p></office:text></office:body></office:document-content>".getBytes());
        }

        Lesung lesung = LESER.lies(datei, "bombe.odt");

        assertThat(alles(lesung).length()).isLessThanOrEqualTo(Textsammler.ZEICHEN_HOECHSTENS);
        assertThat(lesung.unvollstaendig() || lesung.ergebnis() == Ergebnis.BESCHAEDIGT)
                .isTrue();
    }

    @FunctionalInterface
    private interface Bauplan {
        void baue(PDDocument pdf) throws IOException;
    }

    private Lesung pdf(Bauplan plan) throws IOException {
        Path datei = ordner.resolve("test.pdf");
        try (PDDocument pdf = new PDDocument()) {
            plan.baue(pdf);
            pdf.save(datei.toFile());
        }
        return LESER.lies(datei, "test.pdf");
    }

    private static PDPage seite(PDDocument pdf) {
        PDPage seite = new PDPage(PDRectangle.A4);
        pdf.addPage(seite);
        return seite;
    }

    private static void schreibe(PDDocument pdf, PDPage seite, String text) throws IOException {
        try (var inhalt = new PDPageContentStream(pdf, seite, PDPageContentStream.AppendMode.APPEND, true, true)) {
            inhalt.beginText();
            inhalt.setFont(SCHRIFT, 4);
            inhalt.newLineAtOffset(10, 700);
            inhalt.showText(text);
            inhalt.endText();
        }
    }

    private static void zeichneScan(PDDocument pdf, PDPage seite) throws IOException {
        var bild = LosslessFactory.createFromImage(pdf, new BufferedImage(60, 80, BufferedImage.TYPE_INT_RGB));
        try (var inhalt = new PDPageContentStream(pdf, seite)) {
            inhalt.drawImage(
                    bild,
                    0,
                    0,
                    seite.getMediaBox().getWidth(),
                    seite.getMediaBox().getHeight());
        }
    }

    private static Lesung lies(String name) {
        return LESER.lies(datei(name), name);
    }

    static Path datei(String name) {
        return Path.of("src/test/resources/dokumente", name);
    }

    private static String alles(Lesung lesung) {
        return String.join("\n", lesung.seiten().stream().map(Seite::text).toList());
    }

    private static long dunkle(BufferedImage bild) {
        return java.util.Arrays.stream(bild.getRGB(0, 0, bild.getWidth(), bild.getHeight(), null, 0, bild.getWidth()))
                .filter(farbe -> (farbe & 0xff) < 100)
                .count();
    }
}
