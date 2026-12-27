package io.github.damaurer.wuehlmaus.texte;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Iterator;
import javax.imageio.IIOException;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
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

    /** Eine Seite in A4 mit rund 190 dpi: am Bildschirm auch vergrößert scharf, als JPEG einige hundert KB. */
    private static final int ANZEIGE_PUNKTE = 3_500_000;

    /** Eine Seite in A4 mit 300 dpi */
    private static final int KOPIE_PUNKTE = 9_000_000;

    private static final int VORSCHAU_PUNKTE = 450_000;

    private static final float JPEG_GUETE = 0.85f;

    private static final float PDF_MASSSTAB = 300 / 72f;

    private static final int JPEG_ANFANG = 0xFFD8;
    private static final int JPEG_ANGABEN = 0xFFE1;
    private static final int JPEG_BILDDATEN = 0xFFDA;
    private static final int EXIF_AUSRICHTUNG = 0x0112;

    private Seitenbild() {}

    static Graubild ausPdf(Path datei, int nr) throws IOException {
        try (PDDocument pdf = Loader.loadPDF(datei.toFile(), PdfLeser.speicher())) {
            return Graubild.aus(zeichne(pdf, nr, PUNKTE_HOECHSTENS));
        }
    }

    static Graubild ausBild(Path datei, int nr) throws IOException {
        Aufnahme aufnahme = lies(datei, nr);
        Graubild bild = Graubild.aus(aufnahme.bild());
        return (aufnahme.gespiegelt() ? bild.gespiegelt() : bild).gedreht(aufnahme.viertel());
    }

    /**
     * Die Seite in Farbe zum Ansehen, als JPEG.
     *
     * @param drehung zusätzlich, in Grad im Uhrzeigersinn, siehe {@link Erkennung}
     */
    static byte[] zeigePdf(Path datei, int nr, int drehung) throws IOException {
        try (PDDocument pdf = Loader.loadPDF(datei.toFile(), PdfLeser.speicher())) {
            return zeigePdf(pdf, nr, drehung);
        }
    }

    static byte[] zeigePdf(byte[] datei, int nr, int drehung) throws IOException {
        try (PDDocument pdf = Loader.loadPDF(datei)) {
            return zeigePdf(pdf, nr, drehung);
        }
    }

    private static byte[] zeigePdf(PDDocument pdf, int nr, int drehung) throws IOException {
        PdfLeser.uebernimmFormularfelder(pdf);
        BufferedImage bild = zeichne(pdf, nr, ANZEIGE_PUNKTE);
        return jpeg(drehung == 0 ? bild : richteAus(new Aufnahme(bild, false, drehung / 90), ANZEIGE_PUNKTE));
    }

    /** Eine Seite einer Bilddatei, so gut wie sie ist und aufrecht, als JPEG. */
    static byte[] kopiere(Path datei, int nr, int drehung) throws IOException {
        Aufnahme aufnahme = lies(datei, nr);
        return jpeg(richteAus(
                new Aufnahme(aufnahme.bild(), aufnahme.gespiegelt(), aufnahme.viertel() + drehung / 90), KOPIE_PUNKTE));
    }

    /** Wie {@link #zeigePdf}, für Dateien, die selbst ein Bild sind. */
    static byte[] zeigeBild(Path datei, int nr, int drehung) throws IOException {
        Aufnahme aufnahme = lies(datei, nr);
        return jpeg(richteAus(
                new Aufnahme(aufnahme.bild(), aufnahme.gespiegelt(), aufnahme.viertel() + drehung / 90),
                ANZEIGE_PUNKTE));
    }

    /** Das erste Bild der Datei, klein. */
    static byte[] vorschau(Path datei) throws IOException {
        return jpeg(richteAus(lies(datei, 1), VORSCHAU_PUNKTE));
    }

    static byte[] dreheJpeg(byte[] jpeg, int drehung) {
        try {
            BufferedImage bild = ImageIO.read(new ByteArrayInputStream(jpeg));
            return jpeg(richteAus(new Aufnahme(bild, false, drehung / 90), Integer.MAX_VALUE));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Ein Bild, wie es gespeichert ist, und wie es gemeint ist: erst gespiegelt, dann um so viele Viertel
     * im Uhrzeigersinn gedreht.
     */
    private record Aufnahme(BufferedImage bild, boolean gespiegelt, int viertel) {}

    private static BufferedImage zeichne(PDDocument pdf, int nr, int punkteHoechstens) throws IOException {
        PDRectangle groesse = pdf.getPage(nr - 1).getCropBox();
        double massstab = Math.min(
                Math.min(PDF_MASSSTAB, Math.sqrt(punkteHoechstens / (double) groesse.getWidth() / groesse.getHeight())),
                SEITE_HOECHSTENS / (double) Math.max(groesse.getWidth(), groesse.getHeight()));
        PDFRenderer zeichner = new PDFRenderer(pdf);
        zeichner.setSubsamplingAllowed(true);
        return zeichner.renderImage(nr - 1, (float) massstab, ImageType.RGB);
    }

    private static Aufnahme lies(Path datei, int nr) throws IOException {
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
                // Handys speichern das Bild oft liegend und schreiben nur dazu, wie es zu drehen ist.
                return switch (ausrichtung(quelle)) {
                    case 2 -> new Aufnahme(bild, true, 0);
                    case 3 -> new Aufnahme(bild, false, 2);
                    case 4 -> new Aufnahme(bild, true, 2);
                    case 5 -> new Aufnahme(bild, true, 3);
                    case 6 -> new Aufnahme(bild, false, 1);
                    case 7 -> new Aufnahme(bild, true, 1);
                    case 8 -> new Aufnahme(bild, false, 3);
                    default -> new Aufnahme(bild, false, 0);
                };
            } finally {
                leser.dispose();
            }
        }
    }

    /** Aufrecht, verkleinert und auf Weiß, falls etwas durchsichtig ist. */
    private static BufferedImage richteAus(Aufnahme aufnahme, int punkteHoechstens) {
        BufferedImage bild = aufnahme.bild();
        double ziel = Math.min(1, Math.sqrt(punkteHoechstens / (double) bild.getWidth() / bild.getHeight()));
        // In einem Schritt höchstens auf die Hälfte, sonst fallen dünne Striche weg.
        double massstab = Math.max(0.5, ziel);
        AffineTransform lage = AffineTransform.getQuadrantRotateInstance(aufnahme.viertel());
        lage.scale(aufnahme.gespiegelt() ? -massstab : massstab, massstab);
        Rectangle2D rahmen = lage.createTransformedShape(new Rectangle(bild.getWidth(), bild.getHeight()))
                .getBounds2D();
        lage.preConcatenate(AffineTransform.getTranslateInstance(-rahmen.getX(), -rahmen.getY()));
        var ergebnis = new BufferedImage(
                Math.max(1, (int) Math.round(rahmen.getWidth())),
                Math.max(1, (int) Math.round(rahmen.getHeight())),
                BufferedImage.TYPE_INT_RGB);
        Graphics2D stift = ergebnis.createGraphics();
        stift.setColor(Color.WHITE);
        stift.fillRect(0, 0, ergebnis.getWidth(), ergebnis.getHeight());
        stift.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        stift.drawImage(bild, lage, null);
        stift.dispose();
        return massstab > ziel ? richteAus(new Aufnahme(ergebnis, false, 0), punkteHoechstens) : ergebnis;
    }

    private static byte[] jpeg(BufferedImage bild) throws IOException {
        ImageWriter schreiber = ImageIO.getImageWritersByFormatName("jpeg").next();
        var ziel = new ByteArrayOutputStream();
        try (ImageOutputStream ausgabe = ImageIO.createImageOutputStream(ziel)) {
            schreiber.setOutput(ausgabe);
            ImageWriteParam angaben = schreiber.getDefaultWriteParam();
            angaben.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            angaben.setCompressionQuality(JPEG_GUETE);
            schreiber.write(null, new IIOImage(bild, null, null), angaben);
        } finally {
            schreiber.dispose();
        }
        return ziel.toByteArray();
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
