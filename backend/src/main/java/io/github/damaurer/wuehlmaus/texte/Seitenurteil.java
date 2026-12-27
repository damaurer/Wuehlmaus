package io.github.damaurer.wuehlmaus.texte;

import java.io.IOException;

/**
 * Entscheidet, ob der Text einer PDF-Seite zu gebrauchen ist oder ob die Seite als Bild gelesen werden
 * muss. Im Zweifel als Bild: Das kostet nur Zeit, falscher Text führt zu falschen Antworten.
 */
final class Seitenurteil {

    /** Weniger steht auch auf Scans, zum Beispiel ein Stempel oder die Fußzeile einer Scan-App. */
    private static final int WENIG_ZEICHEN = 200;

    /** So viele Buchstaben braucht es, damit der Anteil der Vokale etwas aussagt. */
    private static final int GENUG_BUCHSTABEN = 100;

    private static final String VOKALE = "aeiouyäöüáàâãåæéèêëíìîïóòôõøœúùûýAEIOUYÄÖÜÁÀÂÃÅÆÉÈÊËÍÌÎÏÓÒÔÕØŒÚÙÛÝ";

    /**
     * @param bildanteil wie viel der Seite Bilder bedecken, von 0 bis 1
     * @param leer ob außer Text gar nichts auf der Seite ist
     */
    record Bildinhalt(double bildanteil, boolean leer) {}

    @FunctionalInterface
    interface Bildsuche {
        Bildinhalt suche() throws IOException;
    }

    private Seitenurteil() {}

    /**
     * @param zeichen Zahl der gezeichneten Zeichen
     * @param unlesbar für wie viele davon die Schrift nicht verrät, welcher Buchstabe es ist
     * @param bilder wird nur gefragt, wenn wenig Text da ist
     */
    static boolean brauchbar(String text, int zeichen, int unlesbar, Bildsuche bilder) throws IOException {
        if (unlesbar * 10 > zeichen || vertauscht(text)) {
            return false;
        }
        long sichtbar = text.chars().filter(z -> !Character.isWhitespace(z)).count();
        if (sichtbar >= WENIG_ZEICHEN) {
            return true;
        }
        Bildinhalt inhalt = bilder.suche();
        return sichtbar == 0 ? inhalt.leer() : inhalt.bildanteil() < 0.5;
    }

    /**
     * Manche Programme speichern Schriften mit falscher Zuordnung, dann wird aus „Rechnung“ etwa
     * „Uhfkqxqj“. In europäischen Sprachen ist mindestens jeder dritte Buchstabe ein Vokal.
     */
    private static boolean vertauscht(String text) {
        int buchstaben = 0;
        int vokale = 0;
        for (int i = 0; i < text.length(); i++) {
            char z = text.charAt(i);
            if (Character.UnicodeScript.of(z) == Character.UnicodeScript.LATIN) {
                buchstaben++;
                if (VOKALE.indexOf(z) >= 0) {
                    vokale++;
                }
            }
        }
        return buchstaben >= GENUG_BUCHSTABEN && vokale * 5 < buchstaben;
    }
}
