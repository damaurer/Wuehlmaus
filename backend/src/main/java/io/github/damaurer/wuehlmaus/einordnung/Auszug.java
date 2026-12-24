package io.github.damaurer.wuehlmaus.einordnung;

import java.util.ArrayList;
import java.util.List;

/**
 * Was vom Text eines Dokuments zählt: bei kurzen alles, bei langen die ersten Seiten und danach nur noch
 * Überschriften.
 *
 * @param teilweise es fehlt etwas
 * @param mitAnweisung ein Teil wandte sich an eine KI und ist entfernt
 */
record Auszug(String text, boolean teilweise, boolean mitAnweisung) {

    /** So viel davon ist für Überschriften, wenn nicht alles passt. */
    private static final double ANTEIL_UEBERSCHRIFTEN = 0.2;

    private static final int UEBERSCHRIFT_HOECHSTENS = 80;

    /** @param unvollstaendig von diesen Seiten fehlt schon etwas */
    static Auszug aus(List<String> seiten, boolean unvollstaendig, int zeichen) {
        List<String> bereinigt = seiten.stream().map(KiAnweisungen::entferne).toList();
        boolean mitAnweisung = !bereinigt.equals(seiten);
        String alles = String.join("\n\n", bereinigt).strip();
        if (alles.length() <= zeichen) {
            return new Auszug(alles, unvollstaendig, mitAnweisung);
        }
        int fuerUeberschriften = (int) (zeichen * ANTEIL_UEBERSCHRIFTEN);
        int grenze = zeichen - fuerUeberschriften;
        int zeilenende = alles.lastIndexOf('\n', grenze);
        int ende = zeilenende > grenze / 2 ? zeilenende : grenze;
        StringBuilder text = new StringBuilder(alles.substring(0, ende).strip());
        text.append("\n\n[…]\n");
        for (String zeile : ueberschriften(alles.substring(ende))) {
            if (text.length() + zeile.length() + 1 > zeichen) {
                break;
            }
            text.append(zeile).append('\n');
        }
        return new Auszug(text.toString().strip(), true, mitAnweisung);
    }

    /** Kurze Zeilen, die allein stehen und nicht wie ein Satz oder eine Tabelle aussehen. */
    private static List<String> ueberschriften(String text) {
        List<String> ergebnis = new ArrayList<>();
        String davor = "";
        for (String roh : (Iterable<String>) text.lines()::iterator) {
            String zeile = roh.strip();
            if (davor.isEmpty()
                    && zeile.length() >= 3
                    && zeile.length() <= UEBERSCHRIFT_HOECHSTENS
                    && zeile.matches("[\\p{Lu}§\\d].*\\p{L}.*[^.,;:]")) {
                ergebnis.add(zeile);
            }
            davor = zeile;
        }
        return ergebnis;
    }
}
