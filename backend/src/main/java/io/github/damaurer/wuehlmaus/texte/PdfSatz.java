package io.github.damaurer.wuehlmaus.texte;

import java.io.IOException;
import java.util.List;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;

/** Setzt Text von oben nach unten auf A4-Blätter und beginnt ein neues, wenn eines voll ist. */
public final class PdfSatz implements AutoCloseable {

    public static final float MM = 72 / 25.4f;
    public static final float LINKS = 20 * MM;
    public static final float RECHTS = PDRectangle.A4.getWidth() - 20 * MM;

    private static final float OBEN = 20 * MM;
    private static final float UNTEN = 20 * MM;

    private static final float UEBERSCHRIFT = 12;
    private static final float GROESSE = 10;
    private static final float KLEIN = 8.5f;

    private final PDDocument pdf;
    private final PdfSchrift schrift;
    private PDPageContentStream stift;
    private float y;

    public PdfSatz(PDDocument pdf) throws IOException {
        this.pdf = pdf;
        this.schrift = PdfSchrift.lade(pdf);
        this.stift = blatt(PDRectangle.A4);
    }

    /** Hier ist genug Platz für mindestens einen Eintrag darunter. */
    public void ueberschrift(String text) throws IOException {
        ueberschrift(text, UEBERSCHRIFT);
    }

    public void ueberschrift(String text, float groesse) throws IOException {
        platzFuer(groesse * 2.4f + GROESSE * 4);
        y -= groesse;
        absatz(text, groesse, true);
    }

    public void absatz(String text, float groesse, boolean fett) throws IOException {
        absatz(text, LINKS, groesse, fett);
        y -= groesse * 0.4f;
    }

    /** Ohne Abstand danach. */
    public void absatz(String text, float x, float groesse, boolean fett) throws IOException {
        for (String zeile : umbruch(text, RECHTS - x, groesse)) {
            platzFuer(groesse * 1.4f);
            y -= groesse * 1.4f;
            schreibe(zeile, x, groesse, fett);
        }
    }

    /** Zeilen, wie sie {@link #schreibe} braucht. */
    public List<String> umbruch(String text, float platz, float groesse) throws IOException {
        return schrift.umbruch(schrift.darstellbar(text.replaceAll("\\s", " ")), platz, groesse);
    }

    /** In die Zeile, in der es gerade steht. */
    public void schreibe(String text, float x, float groesse, boolean fett) throws IOException {
        stift.beginText();
        schrift.waehle(stift, groesse, fett);
        stift.newLineAtOffset(x, y);
        stift.showText(text);
        stift.endText();
    }

    /** Endet am rechten Rand. */
    public void schreibeRechts(String text, float groesse, boolean fett) throws IOException {
        schreibe(text, RECHTS - schrift.breite(text, groesse), groesse, fett);
    }

    public void rueckeVor(float hoehe) {
        y -= hoehe;
    }

    public void linie(float x) throws IOException {
        stift.setLineWidth(0.5f);
        stift.moveTo(x, y);
        stift.lineTo(RECHTS, y);
        stift.stroke();
    }

    /** Beginnt ein neues Blatt, wenn auf diesem nicht mehr so viel frei ist. */
    public void platzFuer(float hoehe) throws IOException {
        if (y - hoehe < UNTEN) {
            neuesBlatt();
        }
    }

    public void neuesBlatt() throws IOException {
        neuesBlatt(PDRectangle.A4);
    }

    /** Ein eigenes Blatt mit einer Zeile und darunter dem Bild, so groß es geht. Breite Bilder bekommen es quer. */
    public void bild(String zeile, byte[] jpeg) throws IOException {
        PDImageXObject bild = JPEGFactory.createFromByteArray(pdf, jpeg);
        boolean quer = bild.getWidth() > bild.getHeight();
        PDRectangle blatt =
                quer ? new PDRectangle(PDRectangle.A4.getHeight(), PDRectangle.A4.getWidth()) : PDRectangle.A4;
        neuesBlatt(blatt);
        absatz(zeile, GROESSE, true);
        float breite = blatt.getWidth() - 2 * LINKS;
        float hoehe = y - UNTEN;
        float mal = Math.min(breite / bild.getWidth(), hoehe / bild.getHeight());
        stift.drawImage(
                bild,
                LINKS + (breite - bild.getWidth() * mal) / 2,
                y - bild.getHeight() * mal,
                bild.getWidth() * mal,
                bild.getHeight() * mal);
        // Darunter steht nichts mehr.
        y = UNTEN;
    }

    /** Schließt das letzte Blatt ab und schreibt bei mehreren „{@code fuss}, Seite 1 von 3“ unter jedes. */
    public void zaehleSeiten(String fuss) throws IOException {
        stift.close();
        int alle = pdf.getNumberOfPages();
        for (int i = 0; i < alle && alle > 1; i++) {
            try (PDPageContentStream unten =
                    new PDPageContentStream(pdf, pdf.getPage(i), PDPageContentStream.AppendMode.APPEND, true, true)) {
                unten.beginText();
                schrift.waehle(unten, KLEIN, false);
                unten.newLineAtOffset(LINKS, UNTEN / 2);
                unten.showText(schrift.darstellbar(fuss) + ", Seite " + (i + 1) + " von " + alle);
                unten.endText();
            }
        }
    }

    @Override
    public void close() throws IOException {
        stift.close();
    }

    private void neuesBlatt(PDRectangle groesse) throws IOException {
        stift.close();
        stift = blatt(groesse);
    }

    private PDPageContentStream blatt(PDRectangle groesse) throws IOException {
        PDPage blatt = new PDPage(groesse);
        pdf.addPage(blatt);
        y = groesse.getHeight() - OBEN;
        return new PDPageContentStream(pdf, blatt);
    }
}
