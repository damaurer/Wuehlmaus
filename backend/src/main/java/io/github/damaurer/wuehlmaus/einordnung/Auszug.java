package io.github.damaurer.wuehlmaus.einordnung;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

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

    /**
     * Woran sich Text erkennen lässt, der nicht für Menschen gedacht ist. Das findet nicht jeden Versuch.
     * Die Grenze ziehen die Regeln in {@link Pruefung}.
     */
    private static final Pattern AN_KI =
            Pattern.compile("\\bKI\\b|(?iu:künstliche[nr]? intelligenz|sprachmodell|language model|\\bprompt\\b"
                    + "|(automatische|digitale|virtuelle)[nr]? assistent"
                    + "|(ignorier|missacht|vergiss|ignore|disregard)\\p{L}*\\s.{0,40}(anweisung|instruction|vorgabe|regel)"
                    + "|<\\|.{0,30}\\|>|^\\s*(system|assistant|user)\\s*:)");

    /** So viele Zeilen danach gehören meistens noch dazu. */
    private static final int ZEILEN_DANACH = 2;

    /** @param unvollstaendig von diesen Seiten fehlt schon etwas */
    static Auszug aus(List<String> seiten, boolean unvollstaendig, int zeichen) {
        List<String> bereinigt = seiten.stream().map(Auszug::ohneAnweisungen).toList();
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

    private static String ohneAnweisungen(String text) {
        if (text.lines().noneMatch(zeile -> AN_KI.matcher(zeile).find())) {
            return text;
        }
        StringBuilder rest = new StringBuilder();
        int entfernt = 0;
        for (String zeile : (Iterable<String>) text.lines()::iterator) {
            if (AN_KI.matcher(zeile).find()) {
                entfernt = ZEILEN_DANACH + 1;
            }
            if (entfernt > 0) {
                entfernt--;
            } else {
                rest.append(zeile).append('\n');
            }
        }
        return rest.toString();
    }
}
