package io.github.damaurer.wuehlmaus.texte;

import java.io.IOException;
import java.util.List;

/**
 * Liest Wörter aus dem Bild einer Seite. Wer das tut, ist austauschbar: Alles andere kennt nur diese
 * Schnittstelle und bekommt Bilder, die {@link Bildvorbereitung} schon gerade gerückt hat.
 */
interface Texterkennung {

    /**
     * Ein Wort mit seiner Lage im Bild, in Pixeln.
     *
     * @param sicherheit wie sicher das Wort richtig gelesen ist, von 0 bis 100
     * @param zeile Wörter mit derselben Nummer stehen nebeneinander
     * @param absatz ändert sich, wo ein neuer Absatz beginnt
     */
    record Wort(String text, int links, int oben, int rechts, int unten, int sicherheit, int zeile, int absatz) {}

    /** Von oben nach unten, innerhalb einer Zeile von links nach rechts. */
    List<Wort> erkenne(Graubild bild) throws IOException;

    /**
     * Wie oft das Bild um 90 Grad im Uhrzeigersinn zu drehen ist, damit die Schrift aufrecht steht. Im
     * Zweifel 0.
     */
    int vierteldrehungen(Graubild bild) throws IOException;
}
