package io.github.damaurer.wuehlmaus.vergleiche;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Ein Satz, der den alten und den neuen Preis nennt, zum Beispiel „von 39,95 € auf 44,95 €“.
 *
 * @param anfangNeu Stelle im Text, ebenso die übrigen
 */
record Preissatz(BigDecimal alt, int anfangAlt, int endeAlt, BigDecimal neu, int anfangNeu, int endeNeu) {

    /** So weit davor steht, worum es geht. */
    private static final int DAVOR = 90;

    private static final String GELD = "(?:€|EUR|Euro)(?!\\p{L})";
    private static final String BIS_ZU = "[^\\d.!?;€]{0,40}";

    private static final List<Pattern> MUSTER = List.of(
            muster("(?<!\\p{L})von\\s(?:bisher\\s|derzeit\\s)?" + betrag("alt") + "(?:\\s?" + GELD + ")?" + BIS_ZU
                    + "(?<!\\p{L})auf\\s(?:künftig\\s|dann\\s)?" + betrag("neu") + "\\s?" + GELD),
            muster(betrag("neu") + "\\s?" + GELD + BIS_ZU + "(?:statt|anstelle\\svon)\\s(?:bisher\\s|wie\\sbisher\\s)?"
                    + betrag("alt") + "\\s?" + GELD),
            muster("(?:statt|anstelle)\\s(?:von\\s)?(?:bisher\\s)?" + betrag("alt") + "\\s?" + GELD + BIS_ZU
                    + betrag("neu") + "\\s?" + GELD));

    /** Hier geht es um Einkommen, einen Teil des Vertrags oder um etwas Einmaliges. */
    private static final Pattern ANDERES = muster("gehalt|lohn|rente|kindergeld|vorauszahlung|selbstbeteilig"
            + "|versicherungssumme|deckung|guthaben|limit|rahmen|gebühr für");

    static Optional<Preissatz> finde(String text) {
        for (Pattern eines : MUSTER) {
            Matcher treffer = eines.matcher(text);
            while (treffer.find()) {
                BigDecimal alt = wert(treffer.group("alt"));
                BigDecimal neu = wert(treffer.group("neu"));
                String davor = text.substring(Math.max(0, treffer.start() - DAVOR), treffer.start());
                if (alt.signum() > 0
                        && neu.compareTo(alt) > 0
                        && !ANDERES.matcher(davor).find()) {
                    return Optional.of(new Preissatz(
                            alt,
                            treffer.start("alt"),
                            treffer.end("alt"),
                            neu,
                            treffer.start("neu"),
                            treffer.end("neu")));
                }
            }
        }
        return Optional.empty();
    }

    private static String betrag(String name) {
        return "(?<![\\d.,])(?<" + name + ">\\d{1,3}(?:\\.\\d{3}){1,2}(?:,\\d{2})?|\\d{1,6}(?:,\\d{2})?)(?![\\d,])";
    }

    private static BigDecimal wert(String betrag) {
        return new BigDecimal(betrag.replace(".", "").replace(',', '.')).setScale(2);
    }

    private static Pattern muster(String ausdruck) {
        return Pattern.compile(ausdruck, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }
}
