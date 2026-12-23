package io.github.damaurer.wuehlmaus.testsatz;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;

/** Setzt den Text eines Testdokuments als PDF, mit eingebetteten Schriften und überall gleich. */
final class Schriftsatz implements AutoCloseable {

    private static final float BON_BREITE = 227;
    private static final String DATUM = "\\d{2}\\.\\d{2}\\.\\d{4}";

    private final PDDocument pdf = new PDDocument();
    private final PDFont normal;
    private final PDFont fett;
    private final float groesse;
    private final float breite;
    private final float hoehe;
    private final float rand;

    private PDPageContentStream seite;
    private float y;

    private Schriftsatz(Testdokument dokument) throws IOException {
        // Sonst steckt in der Datei die Uhrzeit.
        pdf.setDocumentId((long) dokument.name().hashCode());
        String schrift = switch (dokument.schrift()) {
            case SANS -> "LiberationSans";
            case SERIF -> "LiberationSerif";
            case MONO -> "LiberationMono";
        };
        normal = lade(schrift + "-Regular.ttf");
        fett = lade(schrift + "-Bold.ttf");
        groesse = dokument.bon() ? 8 : dokument.schrift() == Testdokument.Schrift.MONO ? 9.5f : 10.5f;
        breite = dokument.bon() ? BON_BREITE : PDRectangle.A4.getWidth();
        rand = dokument.bon() ? 14 : 62;
        hoehe = dokument.bon()
                ? 2 * rand + dokument.vorlage().lines().count() * zeilenhoehe(groesse)
                : PDRectangle.A4.getHeight();
    }

    static byte[] setze(Testdokument dokument) throws IOException {
        try (Schriftsatz satz = new Schriftsatz(dokument)) {
            for (String seite : dokument.vorlage().split("\n" + Testdokument.SEITENWECHSEL + "\n")) {
                satz.setzeSeite(seite.lines().toList());
            }
            ByteArrayOutputStream ziel = new ByteArrayOutputStream();
            satz.pdf.save(ziel);
            return ziel.toByteArray();
        }
    }

    private void setzeSeite(List<String> zeilen) throws IOException {
        PDPage blatt = new PDPage(new PDRectangle(breite, hoehe));
        pdf.addPage(blatt);
        y = hoehe - rand;
        try (PDPageContentStream inhalt = new PDPageContentStream(pdf, blatt)) {
            seite = inhalt;
            for (String zeile : zeilen) {
                if (zeile.isEmpty()) {
                    y -= zeilenhoehe(groesse) * 0.8f;
                } else {
                    setzeZeile(Zeile.lies(zeile));
                }
            }
        }
        if (y < rand / 2) {
            throw new IllegalStateException("Der Text passt nicht auf die Seite");
        }
    }

    private void setzeZeile(Zeile zeile) throws IOException {
        String text = zeile.zellen().getFirst();
        switch (zeile.art()) {
            case UEBERSCHRIFT -> setzeAbsatz(text, fett, groesse * 1.35f);
            case ZWISCHENTITEL -> setzeAbsatz(text, fett, groesse);
            case KLEIN -> setzeAbsatz(text, normal, groesse * 0.76f);
            case ABSATZ -> setzeAbsatz(text, normal, groesse);
            case RECHTS -> {
                schreibe(text, breite - rand - weite(text, normal, groesse), normal, groesse);
                y -= zeilenhoehe(groesse);
            }
            case MITTE -> {
                schreibe(text, (breite - weite(text, normal, groesse)) / 2, normal, groesse);
                y -= zeilenhoehe(groesse);
            }
            case TABELLE -> setzeTabelle(zeile.zellen());
        }
    }

    /** Die letzte Spalte steht rechts. Von dreien steht die mittlere nach einem Datum links, sonst auch rechts. */
    private void setzeTabelle(List<String> zellen) throws IOException {
        float satzbreite = breite - 2 * rand;
        float ende = rand;
        for (int i = 0; i < zellen.size(); i++) {
            String zelle = zellen.get(i);
            float weite = weite(zelle, normal, groesse);
            float x;
            if (i == 0) {
                x = rand;
            } else if (i == zellen.size() - 1) {
                x = breite - rand - weite;
            } else if (zellen.getFirst().matches(DATUM)) {
                x = rand + satzbreite * 0.18f;
            } else {
                x = rand + satzbreite * 0.7f - weite;
            }
            if (zelle.isEmpty()) {
                continue;
            }
            if (x < ende) {
                throw new IllegalStateException("Die Tabelle ist zu breit: " + zellen);
            }
            schreibe(zelle, x, normal, groesse);
            ende = x + weite + 4;
        }
        y -= zeilenhoehe(groesse);
    }

    private void setzeAbsatz(String text, PDFont schrift, float grad) throws IOException {
        for (String zeile : umbruch(text, schrift, grad)) {
            schreibe(zeile, rand, schrift, grad);
            y -= zeilenhoehe(grad);
        }
    }

    private List<String> umbruch(String text, PDFont schrift, float grad) throws IOException {
        List<String> zeilen = new ArrayList<>();
        String zeile = "";
        for (String wort : text.split(" ")) {
            String laenger = zeile.isEmpty() ? wort : zeile + " " + wort;
            if (!zeile.isEmpty() && weite(laenger, schrift, grad) > breite - 2 * rand) {
                zeilen.add(zeile);
                zeile = wort;
            } else {
                zeile = laenger;
            }
        }
        zeilen.add(zeile);
        return zeilen;
    }

    private void schreibe(String text, float x, PDFont schrift, float grad) throws IOException {
        seite.beginText();
        seite.setFont(schrift, grad);
        seite.newLineAtOffset(x, y - grad);
        seite.showText(text);
        seite.endText();
    }

    private static float weite(String text, PDFont schrift, float grad) throws IOException {
        return schrift.getStringWidth(text) / 1000 * grad;
    }

    private static float zeilenhoehe(float grad) {
        return grad * 1.36f;
    }

    private PDFont lade(String datei) throws IOException {
        try (var inhalt = Files.newInputStream(Testsatz.ressource("schriften").resolve(datei))) {
            return PDType0Font.load(pdf, inhalt);
        }
    }

    @Override
    public void close() throws IOException {
        pdf.close();
    }
}
