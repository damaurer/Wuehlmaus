package io.github.damaurer.wuehlmaus.texte;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;

/** Die Schrift für PDFs, die die App selbst setzt. */
public final class PdfSchrift {

    /** PDFBox bringt sie mit. Sie kann lateinische, griechische und kyrillische Schrift. */
    private static final String DATEI = "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf";

    private final PDFont schrift;

    private PdfSchrift(PDFont schrift) {
        this.schrift = schrift;
    }

    /** Gilt nur für dieses PDF. */
    public static PdfSchrift lade(PDDocument pdf) throws IOException {
        try (InputStream datei = Objects.requireNonNull(PDDocument.class.getResourceAsStream(DATEI))) {
            return new PdfSchrift(PDType0Font.load(pdf, datei));
        }
    }

    /** Für den Text, der als Nächstes kommt. */
    public void waehle(PDPageContentStream stift, float groesse, boolean fett) throws IOException {
        stift.setFont(schrift, groesse);
        // Eine fette Schrift bringt PDFBox nicht mit.
        stift.setRenderingMode(fett ? RenderingMode.FILL_STROKE : RenderingMode.FILL);
        stift.setLineWidth(0.4f);
    }

    public float breite(String text, float groesse) throws IOException {
        return schrift.getStringWidth(text) / 1000 * groesse;
    }

    /** Zwischen Wörtern, und mitten in einem nur, wenn es allein schon zu lang ist. Leerer Text ergibt keine Zeile. */
    public List<String> umbruch(String text, float platz, float groesse) throws IOException {
        List<String> zeilen = new ArrayList<>();
        String zeile = "";
        for (String wort : text.split(" ")) {
            String laenger = zeile.isEmpty() ? wort : zeile + " " + wort;
            if (breite(laenger, groesse) <= platz) {
                zeile = laenger;
                continue;
            }
            if (!zeile.isEmpty()) {
                zeilen.add(zeile);
            }
            zeile = "";
            for (int zeichen : wort.codePoints().toArray()) {
                String mehr = zeile + Character.toString(zeichen);
                if (breite(mehr, groesse) > platz) {
                    zeilen.add(zeile);
                    mehr = Character.toString(zeichen);
                }
                zeile = mehr;
            }
        }
        if (!zeile.isEmpty()) {
            zeilen.add(zeile);
        }
        return zeilen;
    }

    /** Was die Schrift nicht kennt, zum Beispiel ein Emoji, wird ein Fragezeichen. */
    public String darstellbar(String text) {
        return text.codePoints()
                .mapToObj(Character::toString)
                .map(zeichen -> kennt(zeichen) ? zeichen : "?")
                .collect(Collectors.joining());
    }

    private boolean kennt(String zeichen) {
        try {
            schrift.encode(zeichen);
            return true;
        } catch (IOException | IllegalArgumentException e) {
            return false;
        }
    }
}
