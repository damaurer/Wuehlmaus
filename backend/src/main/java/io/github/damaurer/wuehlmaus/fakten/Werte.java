package io.github.damaurer.wuehlmaus.fakten;

import io.github.damaurer.wuehlmaus.einordnung.Datumsangaben;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Bringt Werte in eine einheitliche Form, damit sich verschiedene Schreibweisen vergleichen lassen. */
final class Werte {

    private static final List<String> MONATE =
            List.of("jan", "feb", "mär", "apr", "mai", "jun", "jul", "aug", "sep", "okt", "nov", "dez");

    private static final String WAEHRUNG = "(?:€|EUR|Euro)";
    private static final String ZAHL = "[-+]?\\s?(?:\\d{1,3}(?:[. ]\\d{3})+|\\d+)";
    /** Mit Währung oder zwei Stellen hinter dem Komma, sonst könnte es auch eine Nummer sein. */
    private static final Pattern BETRAG = Pattern.compile("(?iu)(?:" + WAEHRUNG + "\\s?(?<nach>" + ZAHL
            + "(?:,\\d{2}|,-+)?)|(?<vor>" + ZAHL + "(?:,\\d{2}|,-+)?)\\s?" + WAEHRUNG + "|(?<ohne>" + ZAHL
            + ",\\d{2}))(?<minus>\\s?-)?");

    private static final Pattern MONAT = Pattern.compile(
            "(?iu)(?:(\\d{1,2})\\s?/\\s?|(jan|feb|mär|apr|mai|jun|jul|aug|sep|okt|nov|dez)\\p{L}*\\.?\\s)(\\d{4})");

    /** Zum Beispiel {@code 9450,00} oder {@code 3214 kWh}, aber keine Nummer wie {@code 004711} */
    private static final Pattern MIT_EINHEIT = Pattern.compile(
            "(?<davor>-?)(?<ganze>[1-9]\\d{0,2}(?:[. ]\\d{3})+|[1-9]\\d{3,8})(?<danach>(?:,\\d+)?(?: \\D{1,20})?)");

    private Werte() {}

    /** Nur Buchstaben und Ziffern, in Großbuchstaben. */
    static String zeichen(String wert) {
        return wert.replaceAll("[^\\p{L}\\d]", "").toUpperCase(Locale.ROOT);
    }

    /** „Musterstr. 5, 12345 Musterstadt“ und „Musterstraße 5 / D-12345 Musterstadt“ sind dieselbe. */
    static String anschrift(String wert) {
        return zeichen(wert.replaceAll("(?iu)(?<!\\p{L})D ?- ?(?=\\d{5})", "")
                .replaceAll("(?iu)stra(?:ß|ss)e|str\\b\\.?", "str"));
    }

    /** Zum Beispiel {@code 1234.50} oder {@code -691.00} */
    static Optional<String> betrag(String wert) {
        Matcher treffer = BETRAG.matcher(wert.strip());
        if (!treffer.matches()) {
            return Optional.empty();
        }
        String zahl = treffer.group("nach") != null
                ? treffer.group("nach")
                : treffer.group("vor") != null ? treffer.group("vor") : treffer.group("ohne");
        BigDecimal betrag = new BigDecimal(
                zahl.replaceAll(",-+$", "").replaceAll("[\\s.+]", "").replace(',', '.'));
        return Optional.of((treffer.group("minus") == null ? betrag : betrag.negate())
                .setScale(2, RoundingMode.UNNECESSARY)
                .toPlainString());
    }

    /** {@code 2025-02-13}, oder {@code 2025-02}, wenn nur der Monat dasteht */
    static Optional<String> datum(String wert) {
        Set<LocalDate> tage = Datumsangaben.in(wert);
        if (tage.size() == 1) {
            return Optional.of(tage.iterator().next().toString());
        }
        Matcher treffer = MONAT.matcher(wert.strip());
        if (!tage.isEmpty() || !treffer.matches()) {
            return Optional.empty();
        }
        int monat = treffer.group(1) == null
                ? MONATE.indexOf(treffer.group(2).toLowerCase(Locale.GERMAN)) + 1
                : Integer.parseInt(treffer.group(1));
        return monat >= 1 && monat <= 12 ? Optional.of("%s-%02d".formatted(treffer.group(3), monat)) : Optional.empty();
    }

    /**
     * Ein Muster für denselben Wert in anderer Schreibweise. Kleine Modelle lassen gern den Punkt bei
     * Tausendern weg oder schreiben Tage als {@code 2025-02-13}. Leer, wenn es keine andere gibt.
     */
    static String andereSchreibweise(String wert) {
        if (wert.matches("\\d{4}-\\d{2}-\\d{2}")) {
            return Datumsangaben.in(wert).stream()
                    .map(tag -> "0?%d\\.\\s?(?:0?%d\\.\\s?|(?iu:%s)\\p{L}*\\.?\\s)%d"
                            .formatted(
                                    tag.getDayOfMonth(),
                                    tag.getMonthValue(),
                                    MONATE.get(tag.getMonthValue() - 1),
                                    tag.getYear()))
                    .findFirst()
                    .orElse("");
        }
        Matcher zahl = MIT_EINHEIT.matcher(wert);
        if (!zahl.matches()) {
            return "";
        }
        String ganze = zahl.group("ganze").replaceAll("[. ]", "").replaceAll("(?<=\\d)(?=(\\d{3})+$)", "[. ]?");
        return Pattern.quote(zahl.group("davor")) + ganze + Pattern.quote(zahl.group("danach"));
    }
}
