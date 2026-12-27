package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Nachricht;
import java.util.regex.Pattern;

/** Welche Rechnung jemand meint: „die Rechnung vom Autohaus“ oder nach einer Antwort nur „die Rechnung“. */
final class Rechnungsbezug {

    private static final String RECHNUNG = "(?:(?:die|diese|der|dieser|meine|unsere) )?(?:rechnung|mahnung)";

    private static final Pattern VORIGE = Pattern.compile(RECHNUNG, Pattern.CASE_INSENSITIVE);

    private static final Pattern WOVON = Pattern.compile(
            RECHNUNG + " (?:von|vom|für|über|zu|zum)(?: (?:der|die|das|den|dem))? ",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private Rechnungsbezug() {}

    static Dokumentbezug aus(String was, Auftrag auftrag) {
        Nachricht vorige = auftrag.vorige();
        if (vorige != null && !vorige.karten().isEmpty() && VORIGE.matcher(was).matches()) {
            return new Dokumentbezug(null, null);
        }
        var wovon = WOVON.matcher(was);
        return Dokumentbezug.aus(wovon.lookingAt() ? was.substring(wovon.end()) : was);
    }
}
