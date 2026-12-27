package io.github.damaurer.wuehlmaus.texte;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;

/** Erfundene Formulare zum Ausdrucken, deren Datei keine Felder kennt, für Tests aller Module. */
public final class Testpapier implements AutoCloseable {

    private final PDDocument pdf = new PDDocument();
    private final PDPageContentStream stift;
    private final PDFont schrift;

    private Testpapier() throws IOException {
        PDPage blatt = new PDPage(PDRectangle.A4);
        pdf.addPage(blatt);
        try (InputStream quelle = PDDocument.class.getResourceAsStream(PdfFormular.ERSATZSCHRIFT)) {
            schrift = PDType0Font.load(pdf, quelle);
        }
        stift = new PDPageContentStream(pdf, blatt);
        stift.setLineWidth(0.7f);
    }

    /** Wie vom Amt: umrandete Felder mit kleiner Beschriftung darin, Kästchen, die IBAN Zeichen für Zeichen. */
    public static byte[] kaesten() throws IOException {
        try (Testpapier blatt = new Testpapier()) {
            blatt.schreibe("Stadt Musterhausen, Amt für Betreuung", 50, 795, 10);
            blatt.schreibe("Antrag auf Betreuungszuschuss", 50, 765, 15);
            blatt.schreibe("Bitte vollständig ausfüllen und bis zum 15.02.2027 zurücksenden.", 50, 747, 9);
            blatt.schreibe("1. Angaben zur antragstellenden Person", 50, 720, 11);
            blatt.kasten("Familienname", 50, 685, 250, 28);
            blatt.kasten("Vorname", 300, 685, 245, 28);
            blatt.kasten("Straße, Hausnummer", 50, 657, 250, 28);
            blatt.kasten("PLZ", 300, 657, 70, 28);
            blatt.kasten("Wohnort", 370, 657, 175, 28);
            blatt.kasten("Geburtsdatum", 50, 629, 150, 28);
            blatt.kasten("Telefon (tagsüber)", 200, 629, 170, 28);
            blatt.kasten("E-Mail", 370, 629, 175, 28);
            blatt.schreibe("2. Bankverbindung", 50, 600, 11);
            blatt.schreibe("IBAN", 50, 577, 10);
            for (int i = 0; i < 22; i++) {
                blatt.rahmen(90 + 16 * i, 572, 16, 17);
            }
            blatt.schreibe("3. Weitere Angaben", 50, 540, 11);
            blatt.rahmen(50, 517, 10, 10);
            blatt.schreibe("Ich beziehe bereits Leistungen.", 68, 518, 10);
            blatt.rahmen(50, 497, 10, 10);
            blatt.schreibe("Ich habe weitere Anträge gestellt.", 68, 498, 10);
            blatt.kasten("Begründung", 50, 410, 495, 75);
            blatt.linie(50, 350, 200);
            blatt.schreibe("Ort, Datum", 50, 339, 8);
            blatt.linie(300, 350, 245);
            blatt.schreibe("Unterschrift der antragstellenden Person", 300, 339, 8);
            return blatt.fertig();
        }
    }

    /** Wie vom Verein: Linien und Punkte hinter der Beschriftung. */
    public static byte[] linien() throws IOException {
        try (Testpapier blatt = new Testpapier()) {
            blatt.schreibe("Turnverein Musterhausen 1899 e. V.", 60, 790, 14);
            blatt.schreibe("Anmeldung zur Mitgliedschaft", 60, 765, 12);
            blatt.schreibe("Hiermit erkläre ich meinen Beitritt zum Verein.", 60, 740, 11);
            String[] links = {"Name:", "Vorname:", "Geburtsdatum:", "Straße, Nr.:", "PLZ, Ort:", "Telefon:"};
            for (int i = 0; i < links.length; i++) {
                blatt.schreibe(links[i], 60, 700 - 28 * i, 11);
                blatt.linie(150, 698 - 28 * i, 380);
            }
            blatt.schreibe("E-Mail: " + ".".repeat(110), 60, 532, 11);
            blatt.schreibe("Abteilung: " + "_".repeat(60), 60, 504, 11);
            blatt.schreibe("Bemerkungen:", 60, 476, 11);
            for (int i = 0; i < 3; i++) {
                blatt.linie(150, 474 - 24 * i, 380);
            }
            blatt.schreibe("Den Beitrag bucht der Verein im Januar ab.", 60, 390, 11);
            blatt.schreibe("IBAN:", 60, 362, 11);
            blatt.linie(150, 360, 380);
            blatt.linie(60, 290, 180);
            blatt.schreibe("Ort, Datum", 60, 278, 9);
            blatt.linie(300, 290, 230);
            blatt.schreibe("Unterschrift", 300, 278, 9);
            return blatt.fertig();
        }
    }

    /** Wie vom Versorger: eine Tabelle, links die Beschriftung, rechts der Platz dafür. */
    public static byte[] tabelle() throws IOException {
        try (Testpapier blatt = new Testpapier()) {
            blatt.schreibe("Stadtwerke Musterhausen GmbH", 60, 785, 14);
            blatt.schreibe("Formular zur Änderung Ihrer Kundendaten", 60, 755, 12);
            blatt.schreibe("Bitte füllen Sie alle Zeilen aus und senden Sie uns das Blatt zurück.", 60, 735, 10);
            String[] zeilen = {
                "Name und Vorname",
                "Anschrift",
                "Geburtsdatum",
                "Telefonnummer",
                "E-Mail-Adresse",
                "IBAN",
                "Zählernummer",
                "Zählerstand am Tag der Änderung"
            };
            for (int i = 0; i < zeilen.length; i++) {
                blatt.rahmen(60, 690 - 30 * i, 180, 30);
                blatt.rahmen(240, 690 - 30 * i, 290, 30);
                blatt.schreibe(zeilen[i], 66, 701 - 30 * i, 10);
            }
            blatt.schreibe("Newsletter gewünscht:", 60, 440, 10);
            blatt.rahmen(190, 438, 11, 11);
            blatt.schreibe("ja", 206, 440, 10);
            blatt.rahmen(250, 438, 11, 11);
            blatt.schreibe("nein", 266, 440, 10);
            blatt.linie(60, 370, 200);
            blatt.schreibe("Ort, Datum", 60, 358, 9);
            blatt.linie(320, 370, 210);
            blatt.schreibe("Unterschrift", 320, 358, 9);
            return blatt.fertig();
        }
    }

    /** Linien so blass, dass kein Scanner sie zeigt. */
    public static byte[] ohneLinien() throws IOException {
        try (Testpapier blatt = new Testpapier()) {
            blatt.schreibe("Bücherei Musterhausen", 60, 785, 14);
            blatt.schreibe("Antrag auf einen Leseausweis", 60, 755, 12);
            String[] zeilen = {"Name:", "Anschrift:", "Geburtsdatum:", "Telefon:", "Unterschrift:"};
            for (int i = 0; i < zeilen.length; i++) {
                blatt.schreibe(zeilen[i], 60, 700 - 40 * i, 11);
            }
            return blatt.fertig();
        }
    }

    private void kasten(String beschriftung, float x, float y, float breite, float hoehe) throws IOException {
        rahmen(x, y, breite, hoehe);
        schreibe(beschriftung, x + 3, y + hoehe - 9, 7.5f);
    }

    private void rahmen(float x, float y, float breite, float hoehe) throws IOException {
        stift.addRect(x, y, breite, hoehe);
        stift.stroke();
    }

    private void linie(float x, float y, float breite) throws IOException {
        stift.moveTo(x, y);
        stift.lineTo(x + breite, y);
        stift.stroke();
    }

    private void schreibe(String text, float x, float y, float groesse) throws IOException {
        stift.beginText();
        stift.setFont(schrift, groesse);
        stift.newLineAtOffset(x, y);
        stift.showText(text);
        stift.endText();
    }

    private byte[] fertig() throws IOException {
        stift.close();
        var ziel = new ByteArrayOutputStream();
        pdf.save(ziel);
        return ziel.toByteArray();
    }

    @Override
    public void close() throws IOException {
        pdf.close();
    }
}
