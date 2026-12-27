package io.github.damaurer.wuehlmaus.texte;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.texte.Lesung.Seite;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class SeitenbildTest {

    private static final Dateileser LESER = new Dateileser();

    @TempDir
    private Path ordner;

    @ParameterizedTest
    @ValueSource(strings = {"beleg.heic", "beleg.webp", "beleg.jp2", "beleg.tif"})
    @ExtendWith(MitProgrammen.class)
    void liestJedesBildformat(String name) {
        Path datei = DateileserTest.datei(name);

        assertThat(LESER.lies(datei, name).seiten()).startsWith(Seite.BILD);
        assertThat(LESER.erkenne(datei, name, 1).text()).contains("Garantie bis 2031", "Rechnung Nummer 4711");
    }

    @Test
    @ExtendWith(MitProgrammen.class)
    void einFaxHatMehrereSeiten() {
        Path datei = DateileserTest.datei("beleg.tif");

        assertThat(LESER.lies(datei, "beleg.tif").seiten()).containsExactly(Seite.BILD, Seite.BILD);
        assertThat(LESER.erkenne(datei, "beleg.tif", 2).text()).contains("Zweites Blatt vom Fax");
    }

    /** Dieses Format kommt in Scans mancher Behörden und Geräte vor. */
    @Test
    @ExtendWith(MitProgrammen.class)
    void liestJpeg2000AusPdf() throws IOException {
        Path datei = ordner.resolve("scan.pdf");
        try (PDDocument pdf = new PDDocument()) {
            PDPage seite = new PDPage(new PDRectangle(320, 160));
            pdf.addPage(seite);
            var bild = new PDImageXObject(
                    pdf,
                    Files.newInputStream(DateileserTest.datei("beleg.jp2")),
                    COSName.JPX_DECODE,
                    640,
                    320,
                    8,
                    PDDeviceRGB.INSTANCE);
            try (var inhalt = new PDPageContentStream(pdf, seite)) {
                inhalt.drawImage(bild, 0, 0, 320, 160);
            }
            pdf.save(datei.toFile());
        }

        assertThat(LESER.lies(datei, "scan.pdf").vorschau()).isNotNull();
        assertThat(LESER.erkenne(datei, "scan.pdf", 1).text()).contains("Rechnung Nummer 4711");
    }

    /** Alle acht Angaben, mit denen Handys und Programme sagen, wie das Bild gemeint ist. */
    @ParameterizedTest
    @CsvSource({"1, LO", "2, RO", "3, RU", "4, LU", "5, LO", "6, RO", "7, RU", "8, LU"})
    void drehtFotosWieEinBetrachter(int ausrichtung, String dunkleEcke) throws IOException {
        for (ByteOrder folge : new ByteOrder[] {ByteOrder.BIG_ENDIAN, ByteOrder.LITTLE_ENDIAN}) {
            Graubild bild = Seitenbild.ausBild(foto(ausrichtung, folge), 1);

            assertThat(bild.breite()).isEqualTo(ausrichtung < 5 ? 120 : 80);
            assertThat(bild.hoehe()).isEqualTo(ausrichtung < 5 ? 80 : 120);
            int x = dunkleEcke.startsWith("L") ? 10 : bild.breite() - 10;
            int y = dunkleEcke.endsWith("O") ? 10 : bild.hoehe() - 10;
            assertThat(bild.wert(x, y)).isLessThan(60);
            assertThat(bild.wert(bild.breite() - x, bild.hoehe() - y)).isGreaterThan(200);
        }
    }

    /** Zum Ansehen zählt die Drehung aus der Datei und die aus der Texterkennung. */
    @ParameterizedTest
    @CsvSource({"1, 0, LO", "1, 90, RO", "1, 180, RU", "1, 270, LU", "2, 0, RO", "5, 90, RO", "6, 270, LO", "7, 180, LO"
    })
    void zeigtSeitenAufrecht(int ausrichtung, int drehung, String dunkleEcke) throws IOException {
        byte[] jpeg = LESER.zeige(foto(ausrichtung, ByteOrder.BIG_ENDIAN), "foto.jpg", 1, drehung);

        BufferedImage bild = ImageIO.read(new ByteArrayInputStream(jpeg));
        boolean liegend = ausrichtung < 5 == (drehung % 180 == 0);
        assertThat(bild.getWidth()).isEqualTo(liegend ? 120 : 80);
        assertThat(bild.getHeight()).isEqualTo(liegend ? 80 : 120);
        int x = dunkleEcke.startsWith("L") ? 10 : bild.getWidth() - 10;
        int y = dunkleEcke.endsWith("O") ? 10 : bild.getHeight() - 10;
        assertThat(bild.getRGB(x, y) & 255).isLessThan(60);
        assertThat(bild.getRGB(bild.getWidth() - x, bild.getHeight() - y) & 255).isGreaterThan(200);
    }

    @Test
    void zeigtPdfSeitenInFarbeUndHandlicherGroesse() throws IOException {
        Path datei = ordner.resolve("bunt.pdf");
        try (PDDocument pdf = new PDDocument()) {
            PDPage seite = new PDPage(PDRectangle.A4);
            pdf.addPage(seite);
            try (var inhalt = new PDPageContentStream(pdf, seite)) {
                inhalt.setNonStrokingColor(Color.RED);
                inhalt.addRect(0, 0, PDRectangle.A4.getWidth(), PDRectangle.A4.getHeight() / 2);
                inhalt.fill();
            }
            pdf.save(datei.toFile());
        }

        BufferedImage bild = ImageIO.read(new ByteArrayInputStream(LESER.zeige(datei, "bunt.pdf", 1, 0)));
        BufferedImage kopf = ImageIO.read(new ByteArrayInputStream(LESER.zeige(datei, "bunt.pdf", 1, 180)));

        assertThat(bild.getWidth() * bild.getHeight()).isBetween(3_000_000, 3_600_000);
        assertThat(new Color(bild.getRGB(100, 100)).getGreen()).isGreaterThan(240);
        assertThat(new Color(bild.getRGB(100, bild.getHeight() - 100)).getGreen())
                .isLessThan(20);
        assertThat(new Color(kopf.getRGB(100, 100)).getGreen()).isLessThan(20);
        assertThat(LESER.zeige(datei, "bunt.pdf", 2, 0)).isNull();
    }

    @Test
    void verkleinertRiesigeBilder() throws IOException {
        Path datei = ordner.resolve("riesig.png");
        ImageIO.write(new BufferedImage(9_000, 6_000, BufferedImage.TYPE_BYTE_BINARY), "png", datei.toFile());

        Graubild bild = Seitenbild.ausBild(datei, 1);

        assertThat(bild.punkte().length).isLessThan(17_500_000);
        assertThat((double) bild.breite() / bild.hoehe()).isEqualTo(1.5);
    }

    /** Java macht beim Umrechnen in Graustufen aus dunklem Blau sonst ein mittleres Grau. */
    @Test
    void behaeltDieHelligkeitVonFarben() {
        BufferedImage bild = new BufferedImage(2, 1, BufferedImage.TYPE_INT_ARGB);
        bild.setRGB(0, 0, new Color(20, 30, 90).getRGB());

        Graubild grau = Graubild.aus(bild);

        assertThat(grau.wert(0, 0)).isBetween(30, 36);
        assertThat(grau.wert(1, 0)).as("durchsichtig").isEqualTo(255);
    }

    @Test
    void eineBeschaedigteSeiteIstNurUnlesbar() throws IOException {
        Path datei = Files.write(ordner.resolve("kaputt.jpg"), new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0});

        assertThat(LESER.erkenne(datei, "kaputt.jpg", 1)).isEqualTo(Erkennung.UNLESBAR);
        assertThat(LESER.erkenne(DateileserTest.datei("brief.pdf"), "brief.pdf", 99))
                .isEqualTo(Erkennung.UNLESBAR);
    }

    /** Links oben ist gespeichert eine dunkle Ecke, der Rest ist weiß. */
    private Path foto(int ausrichtung, ByteOrder folge) throws IOException {
        BufferedImage bild = new BufferedImage(120, 80, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 80; y++) {
            for (int x = 0; x < 120; x++) {
                bild.setRGB(x, y, x < 40 && y < 30 ? 0x101010 : 0xF8F8F8);
            }
        }
        var jpeg = new ByteArrayOutputStream();
        ImageIO.write(bild, "jpeg", jpeg);
        ByteBuffer exif = ByteBuffer.allocate(36);
        exif.putShort((short) 0xFFE1).putShort((short) 34).put("Exif\0\0".getBytes(StandardCharsets.US_ASCII));
        exif.order(folge).put((folge == ByteOrder.BIG_ENDIAN ? "MM" : "II").getBytes(StandardCharsets.US_ASCII));
        exif.putShort((short) 42).putInt(8).putShort((short) 1);
        exif.putShort((short) 0x0112).putShort((short) 3).putInt(1).putShort((short) ausrichtung);
        var datei = new ByteArrayOutputStream();
        datei.write(jpeg.toByteArray(), 0, 2);
        datei.write(exif.array());
        datei.write(jpeg.toByteArray(), 2, jpeg.size() - 2);
        return Files.write(ordner.resolve("foto.jpg"), datei.toByteArray());
    }
}
