package io.github.damaurer.wuehlmaus.schreiben;

import io.github.damaurer.wuehlmaus.texte.PdfSchrift;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.jspecify.annotations.Nullable;

/** Setzt ein Schreiben als PDF. Die Anschrift steht dort, wo sie in einem Fensterumschlag zu sehen ist (DIN 5008, Form B). */
final class Briefbogen {

    /**
     * @param absender Name und Anschrift, je Zeile eine
     * @param empfaenger ebenso
     * @param bezug Vertragsnummer und Ähnliches
     * @param name steht unter der Unterschrift
     * @param unterschrift ein PNG. Fehlt, wenn von Hand unterschrieben wird
     */
    record Brief(
            List<String> absender,
            List<String> empfaenger,
            String datum,
            String betreff,
            List<String> bezug,
            String text,
            String name,
            byte @Nullable [] unterschrift) {}

    private static final float MM = 72 / 25.4f;
    private static final float LINKS = 25 * MM;
    private static final float RECHTS = 20 * MM;
    private static final float OBEN = 20 * MM;
    private static final float UNTEN = 22 * MM;
    private static final float ANSCHRIFTENFELD = 50 * MM;
    private static final float DATUMSZEILE = 95 * MM;
    private static final float BREITE = PDRectangle.A4.getWidth() - LINKS - RECHTS;

    private static final float GROESSE = 11;
    private static final float ZEILE = GROESSE * 1.35f;
    private static final float SEITENZAHL = 9;

    /** So viel Platz bleibt auch zum Unterschreiben von Hand. */
    private static final float UNTERSCHRIFT_HOEHE = 18 * MM;

    private static final float UNTERSCHRIFT_BREITE = 60 * MM;

    private final PDDocument pdf;
    private final PdfSchrift schrift;
    private PDPageContentStream stift;
    private float y;

    private Briefbogen(PDDocument pdf, PdfSchrift schrift) throws IOException {
        this.pdf = pdf;
        this.schrift = schrift;
        this.stift = neueSeite();
    }

    static byte[] pdf(Brief brief) {
        try (PDDocument pdf = new PDDocument()) {
            Briefbogen bogen = new Briefbogen(pdf, PdfSchrift.lade(pdf));
            try {
                bogen.setze(brief);
            } finally {
                bogen.stift.close();
            }
            bogen.zaehleSeiten();
            pdf.getDocumentInformation().setTitle(bogen.schrift.darstellbar(brief.betreff()));
            ByteArrayOutputStream fertig = new ByteArrayOutputStream();
            pdf.save(fertig);
            return fertig.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static int seiten(byte[] pdf) {
        try (PDDocument dokument = Loader.loadPDF(pdf)) {
            return dokument.getNumberOfPages();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * @param nr beginnt bei 1
     * @return ein PNG
     */
    static byte[] bild(byte[] pdf, int nr, int dpi) {
        try (PDDocument dokument = Loader.loadPDF(pdf)) {
            BufferedImage bild = new PDFRenderer(dokument).renderImageWithDPI(nr - 1, dpi, ImageType.RGB);
            ByteArrayOutputStream fertig = new ByteArrayOutputStream();
            ImageIO.write(bild, "png", fertig);
            return fertig.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void setze(Brief brief) throws IOException {
        List<String> kopf = brief.absender();
        for (int i = 0; i < kopf.size(); i++) {
            schreibe(kopf.get(i), i == 0);
        }
        y = Math.min(y, PDRectangle.A4.getHeight() - ANSCHRIFTENFELD);
        for (String zeile : brief.empfaenger()) {
            schreibe(zeile, false);
        }
        y = Math.min(y - ZEILE, PDRectangle.A4.getHeight() - DATUMSZEILE);
        String datum = schrift.darstellbar(brief.datum());
        zeile(datum, LINKS + BREITE - schrift.breite(datum, GROESSE), false);
        y -= ZEILE;
        schreibe(brief.betreff(), true);
        for (String zeile : brief.bezug()) {
            schreibe(zeile, false);
        }
        y -= ZEILE;
        for (String zeile : brief.text().split("\n", -1)) {
            schreibe(zeile, false);
        }
        if (y - UNTERSCHRIFT_HOEHE - ZEILE < UNTEN) {
            stift.close();
            stift = neueSeite();
        }
        if (brief.unterschrift() != null) {
            PDImageXObject bild = PDImageXObject.createFromByteArray(pdf, brief.unterschrift(), "unterschrift");
            float masstab =
                    Math.min(UNTERSCHRIFT_BREITE / bild.getWidth(), (UNTERSCHRIFT_HOEHE - 2 * MM) / bild.getHeight());
            stift.drawImage(
                    bild, LINKS, y - UNTERSCHRIFT_HOEHE + MM, bild.getWidth() * masstab, bild.getHeight() * masstab);
        }
        y -= UNTERSCHRIFT_HOEHE;
        schreibe(brief.name(), false);
    }

    /** Eine leere Zeile bleibt eine. */
    private void schreibe(String text, boolean fett) throws IOException {
        List<String> zeilen = schrift.umbruch(schrift.darstellbar(text), BREITE, GROESSE);
        for (String zeile : zeilen.isEmpty() ? List.of("") : zeilen) {
            if (y - ZEILE < UNTEN) {
                stift.close();
                stift = neueSeite();
            }
            zeile(zeile, LINKS, fett);
        }
    }

    private void zeile(String text, float x, boolean fett) throws IOException {
        y -= ZEILE;
        stift.beginText();
        schrift.waehle(stift, GROESSE, fett);
        stift.newLineAtOffset(x, y);
        stift.showText(text);
        stift.endText();
    }

    private PDPageContentStream neueSeite() throws IOException {
        PDPage blatt = new PDPage(PDRectangle.A4);
        pdf.addPage(blatt);
        y = PDRectangle.A4.getHeight() - OBEN;
        return new PDPageContentStream(pdf, blatt);
    }

    private void zaehleSeiten() throws IOException {
        int alle = pdf.getNumberOfPages();
        for (int i = 0; i < alle && alle > 1; i++) {
            try (PDPageContentStream fuss =
                    new PDPageContentStream(pdf, pdf.getPage(i), PDPageContentStream.AppendMode.APPEND, true, true)) {
                fuss.beginText();
                schrift.waehle(fuss, SEITENZAHL, false);
                fuss.newLineAtOffset(LINKS, UNTEN / 2);
                fuss.showText("Seite " + (i + 1) + " von " + alle);
                fuss.endText();
            }
        }
    }
}
