package io.github.damaurer.wuehlmaus.versand;

import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** Der Betreff einer Antwort. Manche Programme erkennen auch daran, zu welchem Verlauf sie gehört. */
public final class Antwortbetreff {

    /** „Re:“ und „WG:“ in den Schreibweisen verschiedener Programme, auch mehrfach. */
    private static final Pattern VORSATZ = Pattern.compile(
            "^(?:\\s*(?:re|aw|antw|antwort|wg|fwd?)(?:\\s*\\[\\d+])?\\s*:)+\\s*", Pattern.CASE_INSENSITIVE);

    private Antwortbetreff() {}

    /** @param betreff der beantworteten E-Mail. Fehlt er, steht nur „Re:“ da */
    public static String zu(@Nullable String betreff) {
        String neu = ("Re: " + ohneVorsatz(betreff)).strip();
        if (neu.length() <= Versandkarten.BETREFF_HOECHSTENS) {
            return neu;
        }
        int ende = Versandkarten.BETREFF_HOECHSTENS;
        return neu.substring(0, Character.isHighSurrogate(neu.charAt(ende - 1)) ? ende - 1 : ende);
    }

    static boolean gleicherVerlauf(@Nullable String betreff, String antwort) {
        return ohneVorsatz(zu(betreff)).equalsIgnoreCase(ohneVorsatz(antwort));
    }

    private static String ohneVorsatz(@Nullable String betreff) {
        return betreff == null
                ? ""
                : VORSATZ.matcher(betreff.replaceAll("\\s+", " "))
                        .replaceFirst("")
                        .strip();
    }
}
