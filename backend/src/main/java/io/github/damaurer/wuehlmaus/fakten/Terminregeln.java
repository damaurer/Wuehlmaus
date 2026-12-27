package io.github.damaurer.wuehlmaus.fakten;

import java.time.LocalTime;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Welches Datum in einem Dokument ein Termin ist. Die meisten sind keiner, etwa der Beginn eines Vertrags. Feste Regeln
 * entscheiden das: Entweder heißt es wie ein Termin, oder gleich dahinter steht eine Uhrzeit.
 */
final class Terminregeln {

    /** So viel vom Text hinter dem Datum reicht für die Uhrzeit. */
    static final int ZEICHEN_DANACH = 80;

    private static final Pattern TERMIN =
            muster("termin|besichtig|ables(?:ung|e)|elternabend|elternsprech|sprechstunde|"
                    + "sprechtag|untersuchung|vorsorge|impfung|behandlung|operation|versammlung|veranstaltung|sitzung|verhandlung|"
                    + "anhörung|prüfung|klausur|fest\\b|feier|konzert|vorstellung|treffen|abfahrt|abflug|hinflug|rückflug|"
                    + "anreise|abreise|ausflug|fahrt\\b|übergabe|abholung|lieferung|montage|wartung|reparatur|begehung|"
                    + "eröffnung|schulung|seminar|abschaltung");

    /** Solche Tage gehören zu Geld oder Verträgen, auch wenn „Termin“ dabeisteht. */
    private static final Pattern KEIN_TERMIN =
            muster("rechnung|beleg|buchung(?!stermin)|zahl|einzug|lastschrift|fällig|kündig|vertrag|laufzeit|gültig|"
                    + "geburt|garantie|gewähr|zeitraum|bescheid|ausgestellt|erstellt");

    private static final Pattern UHRZEIT = muster("^(?:[\\s,;|()–-]|(?:mo|diens|donners|frei|sams|sonn)n?tag|mittwoch|"
            + "um|ab|von|zwischen|gegen|uhrzeit|beginn|einlass|:)*"
            + "(?<![\\d.])(?<stunde>[01]?\\d|2[0-3])(?:(?<trenner>[:.])(?<minute>[0-5]\\d))?(?![\\d.:])"
            + "(?<uhr>\\s*(?:uhr)?(?:\\s*(?:-|–|bis|und)\\s*\\d{1,2}(?:[:.]\\d{2})?)?\\s*uhr|\\s*uhr)?");

    private Terminregeln() {}

    /** @param danach der Text gleich hinter dem Datum */
    static boolean istTermin(@Nullable String bezeichnung, String danach) {
        String name = bezeichnung == null ? "" : bezeichnung;
        return !KEIN_TERMIN.matcher(name).find()
                && (TERMIN.matcher(name).find() || uhrzeit(danach).isPresent());
    }

    /** Bei „zwischen 8 und 11 Uhr“ der Anfang. */
    static Optional<LocalTime> uhrzeit(String danach) {
        Matcher treffer = UHRZEIT.matcher(danach);
        // Ohne „Uhr“ ist nur „10:30“ eindeutig. „10.50“ kann auch ein Betrag sein.
        if (!treffer.find() || treffer.group("uhr") == null && !":".equals(treffer.group("trenner"))) {
            return Optional.empty();
        }
        String minute = treffer.group("minute");
        return Optional.of(
                LocalTime.of(Integer.parseInt(treffer.group("stunde")), minute == null ? 0 : Integer.parseInt(minute)));
    }

    private static Pattern muster(String ausdruck) {
        return Pattern.compile(ausdruck, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }
}
