package io.github.damaurer.wuehlmaus.notfall;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Ob jemand in einen Text ein Passwort geschrieben hat, statt den Ort zu nennen, an dem es liegt. Das ist eine Hilfe gegen
 * Versehen. Ein einfaches Wort nach „Passwort:“ erkennt sie nicht, denn dort könnte auch ein Ort stehen.
 */
final class Geheimnispruefung {

    private static final List<String> BEZEICHNUNGEN =
            List.of("passwort", "kennwort", "password", "passwd", "passphrase", "pin", "puk", "geheimzahl");

    private static final Set<String> DAZWISCHEN = Set.of("ist", "lautet", "heißt", "war", "");

    private static final Pattern LEERRAUM = Pattern.compile("[\\s:=]");
    private static final Pattern RAND = Pattern.compile("[,.;()„“\"']");
    private static final Pattern ZEICHEN = Pattern.compile("[0-9!$%&#@+*?_§~^]");

    private Geheimnispruefung() {}

    static boolean enthaeltGeheimnis(String text) {
        String[] woerter = LEERRAUM.split(text);
        for (int i = 0; i < woerter.length; i++) {
            if (!istBezeichnung(woerter[i])) {
                continue;
            }
            int naechstes = i + 1;
            while (naechstes < woerter.length && DAZWISCHEN.contains(klein(woerter[naechstes]))) {
                naechstes++;
            }
            if (naechstes < woerter.length && siehtGeheimAus(woerter[naechstes])) {
                return true;
            }
        }
        return false;
    }

    /** Auch „WLAN-Passwort“ und „Karten-PIN“. */
    private static boolean istBezeichnung(String wort) {
        String klein = klein(wort);
        return BEZEICHNUNGEN.stream().anyMatch(b -> klein.equals(b) || klein.endsWith("-" + b))
                || klein.endsWith("passwort")
                || klein.endsWith("kennwort");
    }

    private static boolean siehtGeheimAus(String wort) {
        String ohneRand = RAND.matcher(wort).replaceAll("");
        return ohneRand.length() >= 4 && ZEICHEN.matcher(ohneRand).find();
    }

    private static String klein(String wort) {
        return RAND.matcher(wort).replaceAll("").toLowerCase(Locale.GERMAN);
    }
}
