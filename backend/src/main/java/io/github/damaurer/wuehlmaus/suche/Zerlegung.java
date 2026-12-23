package io.github.damaurer.wuehlmaus.suche;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntPredicate;

/**
 * Teilt den Text einer Seite in Abschnitte, die sich etwas überlappen. Jeder ist ein unverändertes
 * Stück des Textes und endet möglichst dort, wo auch der Text eine Pause macht.
 *
 * <p>Ohne reguläre Ausdrücke: Mit Millionen Leerzeichen am Stück liefen sie stundenlang.
 */
final class Zerlegung {

    /**
     * Etwa eine halbe Seite. Kürzere fanden mit den Testdokumenten nicht mehr, brauchten aber mehr
     * Vektoren. Mehr als 2.000 Zeichen liest das eingebaute Modell nicht.
     */
    static final int ZEICHEN_HOECHSTENS = 1200;

    /** So viel steht höchstens in zwei Abschnitten, damit an der Grenze kein Zusammenhang verloren geht. */
    static final int UEBERLAPPUNG = 200;

    private Zerlegung() {}

    static List<String> zerlege(String text) {
        List<String> abschnitte = new ArrayList<>();
        int schluss = ohneLeeresAmEnde(text, 0, text.length());
        int anfang = naechstesZeichen(text, 0, schluss);
        while (anfang < schluss) {
            int ende = schluss - anfang <= ZEICHEN_HOECHSTENS
                    ? schluss
                    : bruch(text, anfang + ZEICHEN_HOECHSTENS / 2, anfang + ZEICHEN_HOECHSTENS);
            abschnitte.add(text.substring(anfang, ohneLeeresAmEnde(text, anfang, ende)));
            if (ende == schluss) {
                break;
            }
            anfang = naechstesZeichen(text, wiederaufnahme(text, ende - UEBERLAPPUNG, ende), schluss);
        }
        return abschnitte;
    }

    /** Die letzte gute Stelle in diesem Bereich: Absatz, Zeile, Satz, Wort, zur Not mittendrin. */
    private static int bruch(String text, int von, int bis) {
        List<IntPredicate> stellen = List.of(
                i -> text.charAt(i - 1) == '\n' && text.charAt(i - 2) == '\n',
                i -> text.charAt(i - 1) == '\n',
                i -> leer(text.charAt(i - 1)) && ".!?".indexOf(text.charAt(i - 2)) >= 0,
                i -> leer(text.charAt(i - 1)));
        for (IntPredicate stelle : stellen) {
            for (int i = bis; i > von; i--) {
                if (stelle.test(i)) {
                    return i;
                }
            }
        }
        return ganzesZeichen(text, bis);
    }

    /** Wo der nächste Abschnitt beginnt: am Anfang einer Zeile oder wenigstens eines Wortes. */
    private static int wiederaufnahme(String text, int von, int ende) {
        List<IntPredicate> stellen = List.of(i -> text.charAt(i - 1) == '\n', i -> leer(text.charAt(i - 1)));
        for (IntPredicate stelle : stellen) {
            for (int i = von; i < ende; i++) {
                if (stelle.test(i)) {
                    return i;
                }
            }
        }
        return ganzesZeichen(text, von);
    }

    /** Emojis und seltene Schriftzeichen belegen zwei Stellen, dazwischen wird nicht getrennt. */
    private static int ganzesZeichen(String text, int stelle) {
        return Character.isSurrogatePair(text.charAt(stelle - 1), text.charAt(stelle)) ? stelle - 1 : stelle;
    }

    private static int naechstesZeichen(String text, int ab, int schluss) {
        int i = ab;
        while (i < schluss && leer(text.charAt(i))) {
            i++;
        }
        return i;
    }

    private static int ohneLeeresAmEnde(String text, int anfang, int ende) {
        int i = ende;
        while (i > anfang && leer(text.charAt(i - 1))) {
            i--;
        }
        return i;
    }

    private static boolean leer(char zeichen) {
        return Character.isWhitespace(zeichen) || Character.isSpaceChar(zeichen);
    }
}
