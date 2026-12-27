package io.github.damaurer.wuehlmaus.stammdaten;

import io.github.damaurer.wuehlmaus.fakten.Faktart;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Faktangabe;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Pruefstand;
import java.util.Arrays;
import java.util.Objects;

/** Erkennt, ob die Texterkennung einen bekannten Wert nur verlesen hat. */
final class Lesefehler {

    /** So viele Zeichen darf sie verlesen haben. */
    private static final int VERLESEN_HOECHSTENS = 2;

    private Lesefehler() {}

    /** Auf Scans steht dieselbe Anschrift jedes Mal ein wenig anders. */
    static boolean istDerselbe(String bekannt, String gelesen, Faktangabe angabe) {
        return bekannt.equals(gelesen)
                || angabe.art() == Faktart.ANSCHRIFT
                        && angabe.pruefung() == Pruefstand.OFFEN
                        && Objects.equals(bekannt.replaceAll("\\D+", " "), gelesen.replaceAll("\\D+", " "))
                        && abstand(bekannt, gelesen) <= VERLESEN_HOECHSTENS;
    }

    /**
     * Ob ein von einem Bild abgelesener Wert wahrscheinlich der bekannte ist. Sicher ist das nicht, auch ein neuer kann
     * ihm ähneln.
     */
    static boolean istVermutlichDerselbe(String bekannt, String gelesen, Faktangabe angabe) {
        return angabe.pruefung() == Pruefstand.OFFEN
                && bekannt.length() == gelesen.length()
                && abstand(bekannt, gelesen) <= VERLESEN_HOECHSTENS;
    }

    /** Wie viele Buchstaben sich unterscheiden (Levenshtein). */
    private static int abstand(String a, String b) {
        int[] vorige = new int[b.length() + 1];
        Arrays.setAll(vorige, i -> i);
        for (int i = 1; i <= a.length(); i++) {
            int[] zeile = new int[b.length() + 1];
            zeile[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int ersetzt = vorige[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1);
                zeile[j] = Math.min(ersetzt, Math.min(vorige[j], zeile[j - 1]) + 1);
            }
            vorige = zeile;
        }
        return vorige[b.length()];
    }
}
