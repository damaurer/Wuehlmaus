package io.github.damaurer.wuehlmaus.dokumente;

import com.google.zxing.WriterException;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.google.zxing.qrcode.encoder.ByteMatrix;
import com.google.zxing.qrcode.encoder.Encoder;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Orte.Ort;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Etiketten zum Ausdrucken auf normalem Papier und Ausschneiden. Sie passen auch auf schmale Ordnerrücken. Der
 * QR-Code enthält nur die Adresse der Wühlmaus und die Nummer des Orts, keinen Namen und nichts über den Inhalt.
 */
@Component
class Etiketten {

    static final int JE_REIHE = 4;
    static final int REIHEN = 4;

    /** Zwanzig Blätter, und die Nummern passen noch in eine Adresse. */
    private static final int HOECHSTENS = 20 * JE_REIHE * REIHEN;

    private static final float MM = 72 / 25.4f;
    static final float BREITE = 46 * MM;
    static final float HOEHE = 66 * MM;
    private static final float RAND = 2 * MM;
    private static final float CODE = 38 * MM;
    /** So viele helle Felder ringsum verlangt die Norm, sonst findet ihn die Kamera schlecht. */
    private static final int RUHEZONE = 4;

    private static final float SCHNITTMARKE = 2 * MM;

    /** In dieser Größe steht der Name, sobald er damit in {@link #NAMENSZEILEN} passt. */
    private static final float[] NAMENSGROESSEN = {15, 13, 11, 9};

    private static final int NAMENSZEILEN = 3;
    private static final float PFADGROESSE = 7;
    private static final int PFADZEILEN = 2;
    private static final float ZEILENABSTAND = 1.15f;

    /** PDFBox bringt sie mit. Sie kann lateinische, griechische und kyrillische Schrift. */
    private static final String SCHRIFT = "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf";

    private final Orte orte;

    Etiketten(Orte orte) {
        this.orte = orte;
    }

    /**
     * @param nummern der Orte, in dieser Reihenfolge
     * @param adresse unter der die Wühlmaus gerade geöffnet ist, zum Beispiel {@code https://wuehlmaus.local}
     */
    byte[] pdf(List<Long> nummern, String adresse) {
        List<Ort> gewaehlt = nummern.stream().distinct().map(orte::finde).toList();
        if (gewaehlt.isEmpty() || gewaehlt.size() > HOECHSTENS) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("etikett.fehler.anzahl", "hoechstens", HOECHSTENS));
        }
        try (PDDocument pdf = new PDDocument();
                InputStream datei = Objects.requireNonNull(PDDocument.class.getResourceAsStream(SCHRIFT))) {
            PDFont schrift = PDType0Font.load(pdf, datei);
            int jeBlatt = JE_REIHE * REIHEN;
            for (int ab = 0; ab < gewaehlt.size(); ab += jeBlatt) {
                PDPage blatt = new PDPage(PDRectangle.A4);
                pdf.addPage(blatt);
                try (PDPageContentStream stift = new PDPageContentStream(pdf, blatt)) {
                    List<Ort> darauf = gewaehlt.subList(ab, Math.min(ab + jeBlatt, gewaehlt.size()));
                    for (int platz = 0; platz < darauf.size(); platz++) {
                        zeichne(stift, schrift, darauf.get(platz), adresse, links(platz), unten(platz));
                    }
                }
            }
            ByteArrayOutputStream fertig = new ByteArrayOutputStream();
            pdf.save(fertig);
            return fertig.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static String adresseVon(String adresse, long nummer) {
        return adresse + "/ablageorte/" + nummer;
    }

    /** Linker Rand des Etiketts auf dem Blatt, von links nach rechts und dann von oben nach unten. */
    static float links(int platz) {
        return (PDRectangle.A4.getWidth() - JE_REIHE * BREITE) / 2 + platz % JE_REIHE * BREITE;
    }

    static float unten(int platz) {
        return (PDRectangle.A4.getHeight() + REIHEN * HOEHE) / 2 - (platz / JE_REIHE + 1) * HOEHE;
    }

    private void zeichne(PDPageContentStream stift, PDFont schrift, Ort ort, String adresse, float x, float y)
            throws IOException {
        zeichneSchnittmarken(stift, x, y);
        float y0 = y + HOEHE - RAND - CODE;
        zeichneCode(stift, adresseVon(adresse, ort.nummer()), x + (BREITE - CODE) / 2, y0);

        float platz = BREITE - 2 * RAND;
        String name = darstellbar(schrift, ort.name());
        float groesse = NAMENSGROESSEN[NAMENSGROESSEN.length - 1];
        for (float versuch : NAMENSGROESSEN) {
            if (umbruch(schrift, versuch, platz, name).size() <= NAMENSZEILEN) {
                groesse = versuch;
                break;
            }
        }
        y0 = schreibe(stift, schrift, groesse, NAMENSZEILEN, name, x, y0);
        // Worin er steht, damit er dorthin zurückfindet.
        List<String> pfad = orte.pfad(ort.id());
        String worin = String.join(" › ", pfad.subList(0, pfad.size() - 1));
        schreibe(stift, schrift, PFADGROESSE, PFADZEILEN, darstellbar(schrift, worin), x, y0 - MM);
    }

    /** An jeder Ecke ein kleines Kreuz. Nebeneinander liegende Etiketten teilen sich die Kreuze. */
    private static void zeichneSchnittmarken(PDPageContentStream stift, float x, float y) throws IOException {
        stift.setLineWidth(0.4f);
        stift.setStrokingColor(0.5f);
        for (float ecke : new float[] {x, x + BREITE}) {
            for (float kante : new float[] {y, y + HOEHE}) {
                stift.moveTo(ecke - SCHNITTMARKE, kante);
                stift.lineTo(ecke + SCHNITTMARKE, kante);
                stift.moveTo(ecke, kante - SCHNITTMARKE);
                stift.lineTo(ecke, kante + SCHNITTMARKE);
            }
        }
        stift.stroke();
    }

    private static void zeichneCode(PDPageContentStream stift, String inhalt, float x, float y) throws IOException {
        ByteMatrix felder;
        try {
            felder = Encoder.encode(inhalt, ErrorCorrectionLevel.Q).getMatrix();
        } catch (WriterException e) {
            throw new IllegalArgumentException("Die Adresse passt in keinen QR-Code", e);
        }
        int breite = felder.getWidth();
        float feld = CODE / (breite + 2 * RUHEZONE);
        for (int zeile = 0; zeile < breite; zeile++) {
            for (int spalte = 0; spalte < breite; spalte++) {
                int ab = spalte;
                while (spalte < breite && felder.get(spalte, zeile) == 1) {
                    spalte++;
                }
                if (spalte > ab) {
                    stift.addRect(
                            x + (RUHEZONE + ab) * feld,
                            y + (RUHEZONE + breite - 1 - zeile) * feld,
                            (spalte - ab) * feld,
                            feld);
                }
            }
        }
        stift.fill();
    }

    /** @return wo die nächste Zeile beginnt */
    private static float schreibe(
            PDPageContentStream stift, PDFont schrift, float groesse, int hoechstens, String text, float x, float oben)
            throws IOException {
        List<String> zeilen = umbruch(schrift, groesse, BREITE - 2 * RAND, text);
        for (int i = 0; i < Math.min(zeilen.size(), hoechstens); i++) {
            String zeile = zeilen.get(i);
            if (i == hoechstens - 1 && zeilen.size() > hoechstens) {
                zeile = zeile.substring(0, zeile.offsetByCodePoints(zeile.length(), -1)) + "…";
            }
            oben -= groesse * ZEILENABSTAND;
            stift.beginText();
            stift.setFont(schrift, groesse);
            stift.newLineAtOffset(x + (BREITE - breite(schrift, groesse, zeile)) / 2, oben);
            stift.showText(zeile);
            stift.endText();
        }
        return oben;
    }

    /** Zwischen Wörtern, und mitten in einem nur, wenn es allein schon zu lang ist. */
    private static List<String> umbruch(PDFont schrift, float groesse, float platz, String text) throws IOException {
        List<String> zeilen = new ArrayList<>();
        String zeile = "";
        for (String wort : text.split(" ")) {
            String laenger = zeile.isEmpty() ? wort : zeile + " " + wort;
            if (breite(schrift, groesse, laenger) <= platz) {
                zeile = laenger;
                continue;
            }
            if (!zeile.isEmpty()) {
                zeilen.add(zeile);
            }
            zeile = "";
            for (int zeichen : wort.codePoints().toArray()) {
                String mehr = zeile + Character.toString(zeichen);
                if (breite(schrift, groesse, mehr) > platz) {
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

    private static float breite(PDFont schrift, float groesse, String text) throws IOException {
        return schrift.getStringWidth(text) / 1000 * groesse;
    }

    /** Was die Schrift nicht kennt, zum Beispiel ein Emoji, wird ein Fragezeichen. Der Code geht trotzdem. */
    private static String darstellbar(PDFont schrift, String text) {
        return text.codePoints()
                .mapToObj(Character::toString)
                .map(zeichen -> kennt(schrift, zeichen) ? zeichen : "?")
                .collect(Collectors.joining());
    }

    private static boolean kennt(PDFont schrift, String zeichen) {
        try {
            schrift.encode(zeichen);
            return true;
        } catch (IOException | IllegalArgumentException e) {
            return false;
        }
    }
}
