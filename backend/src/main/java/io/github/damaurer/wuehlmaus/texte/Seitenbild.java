package io.github.damaurer.wuehlmaus.texte;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Iterator;
import javax.imageio.IIOException;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;

/** Holt eine Seite als Bild aus der Datei, so wie sie auch ein Betrachter anzeigt. */
final class Seitenbild {

    /** Das ist eine Seite in A3 mit 300 dpi. Größere Bilder werden verkleinert. */
    private static final int PUNKTE_HOECHSTENS = 17_500_000;

    /** Mehr nimmt Tesseract nicht an. */
    private static final int SEITE_HOECHSTENS = 30_000;

    private static final float PDF_MASSSTAB = 300 / 72f;

    private static final int JPEG_ANFANG = 0xFFD8;
    private static final int JPEG_ANGABEN = 0xFFE1;
    private static final int JPEG_BILDDATEN = 0xFFDA;
    private static final int EXIF_AUSRICHTUNG = 0x0112;

    private Seitenbild() {}

    static Graubild ausPdf(Path datei, int nr) throws IOException {
        try (PDDocument pdf = Loader.loadPDF(datei.toFile(), PdfLeser.speicher())) {
            PDRectangle groesse = pdf.getPage(nr - 1).getCropBox();
            double massstab = Math.min(
                    Math.min(
                            PDF_MASSSTAB,
                            Math.sqrt(PUNKTE_HOECHSTENS / (double) groesse.getWidth() / groesse.getHeight())),
                    SEITE_HOECHSTENS / (double) Math.max(groesse.getWidth(), groesse.getHeight()));
            PDFRenderer zeichner = new PDFRenderer(pdf);
            zeichner.setSubsamplingAllowed(true);
            return Graubild.aus(zeichner.renderImage(nr - 1, (float) massstab, ImageType.RGB));
        }
    }

    static Graubild ausBild(Path datei, int nr) throws IOException {
        try (ImageInputStream quelle = ImageIO.createImageInputStream(datei.toFile())) {
            ImageReader leser = leser(quelle);
            try {
                leser.setInput(quelle, false);
                int breite = leser.getWidth(nr - 1);
                int hoehe = leser.getHeight(nr - 1);
                int schritt = (int) Math.ceil(Math.max(
                        Math.sqrt((double) breite * hoehe / PUNKTE_HOECHSTENS),
                        Math.max(breite, hoehe) / (double) SEITE_HOECHSTENS));
                ImageReadParam angaben = leser.getDefaultReadParam();
                angaben.setSourceSubsampling(Math.max(1, schritt), Math.max(1, schritt), 0, 0);
                BufferedImage bild = leser.read(nr - 1, angaben);
                return richteAus(Graubild.aus(bild), ausrichtung(quelle));
            } finally {
                leser.dispose();
            }
        }
    }

    /** Faxe und Scanner legen mehrere Seiten in eine TIFF-Datei. */
    static int zaehleSeiten(Path datei) throws IOException {
        try (ImageInputStream quelle = ImageIO.createImageInputStream(datei.toFile())) {
            ImageReader leser = leser(quelle);
            try {
                leser.setInput(quelle, false);
                return Math.max(1, leser.getNumImages(true));
            } finally {
                leser.dispose();
            }
        }
    }

    private static ImageReader leser(ImageInputStream quelle) throws IOException {
        Iterator<ImageReader> passende = ImageIO.getImageReaders(quelle);
        if (!passende.hasNext()) {
            throw new IIOException("Unbekanntes Bildformat");
        }
        return passende.next();
    }

    /** Handys speichern das Bild oft liegend und schreiben nur dazu, wie es zu drehen ist. */
    private static Graubild richteAus(Graubild bild, int ausrichtung) {
        return switch (ausrichtung) {
            case 2 -> bild.gespiegelt();
            case 3 -> bild.gedreht(2);
            case 4 -> bild.gespiegelt().gedreht(2);
            case 5 -> bild.gespiegelt().gedreht(3);
            case 6 -> bild.gedreht(1);
            case 7 -> bild.gespiegelt().gedreht(1);
            case 8 -> bild.gedreht(3);
            default -> bild;
        };
    }

    /**
     * Die Angabe aus EXIF, von 1 bis 8, ohne Angabe 1. Sucht selbst danach, denn Java lehnt die Angaben
     * vieler Fotos als regelwidrig ab.
     */
    private static int ausrichtung(ImageInputStream quelle) {
        try {
            quelle.seek(0);
            quelle.setByteOrder(ByteOrder.BIG_ENDIAN);
            if (quelle.readUnsignedShort() != JPEG_ANFANG) {
                return 1;
            }
            for (int marke = quelle.readUnsignedShort();
                    marke >= 0xFF00 && marke != JPEG_BILDDATEN;
                    marke = quelle.readUnsignedShort()) {
                byte[] inhalt = new byte[quelle.readUnsignedShort() - 2];
                quelle.readFully(inhalt);
                if (marke == JPEG_ANGABEN && new String(inhalt, StandardCharsets.ISO_8859_1).startsWith("Exif")) {
                    return ausrichtung(inhalt);
                }
            }
        } catch (IOException | RuntimeException e) {
            // Beschädigte Angaben: Dann findet die Texterkennung selbst heraus, wo oben ist.
        }
        return 1;
    }

    private static int ausrichtung(byte[] exif) {
        ByteBuffer tiff = ByteBuffer.wrap(exif, 6, exif.length - 6).slice();
        tiff.order(tiff.get(0) == 'I' ? ByteOrder.LITTLE_ENDIAN : ByteOrder.BIG_ENDIAN);
        int stelle = tiff.getInt(4);
        int anzahl = tiff.getShort(stelle) & 0xFFFF;
        for (int i = 0; i < anzahl; i++) {
            int eintrag = stelle + 2 + 12 * i;
            if (tiff.getShort(eintrag) == EXIF_AUSRICHTUNG) {
                return tiff.getShort(eintrag + 8);
            }
        }
        return 1;
    }
}
