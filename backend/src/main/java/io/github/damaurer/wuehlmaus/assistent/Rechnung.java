package io.github.damaurer.wuehlmaus.assistent;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * Rechnet mit Werten aus Dokumenten, denn kleine Modelle verrechnen sich.
 *
 * @param ergebnis samt Einheit
 * @param weg etwa „487,36 EUR − 455,10 EUR“
 */
record Rechnung(String ergebnis, String weg) {

    enum Art {
        KEINE,
        SUMME,
        DIFFERENZ
    }

    private static final Pattern WERT =
            Pattern.compile("\\s*(-?(?:\\d{1,3}(?:\\.\\d{3})+|\\d+)(?:,\\d+)?)\\s*([\\p{L}€%][\\p{L}€%²³]*)?\\s*");

    private record Wert(BigDecimal zahl, String einheit) {}

    /** @return {@code null}, wenn sich die Werte so nicht verrechnen lassen, etwa EUR mit kWh */
    static @Nullable Rechnung aus(Art art, List<String> angaben) {
        List<Wert> werte = new ArrayList<>();
        for (String angabe : angaben) {
            Matcher treffer = WERT.matcher(angabe);
            if (!treffer.matches()) {
                return null;
            }
            werte.add(new Wert(
                    new BigDecimal(treffer.group(1).replace(".", "").replace(',', '.')), einheit(treffer.group(2))));
        }
        boolean anzahlPasst = art == Art.SUMME ? werte.size() > 1 : art == Art.DIFFERENZ && werte.size() == 2;
        if (!anzahlPasst || werte.stream().map(Wert::einheit).distinct().count() > 1) {
            return null;
        }
        BigDecimal ergebnis = art == Art.SUMME
                ? werte.stream().map(Wert::zahl).reduce(BigDecimal.ZERO, BigDecimal::add)
                // Gefragt ist nach dem Unterschied. Was größer war, sagt schon der Satz.
                : werte.get(0).zahl().subtract(werte.get(1).zahl()).abs();
        List<Wert> reihenfolge = art == Art.DIFFERENZ
                ? werte.stream().sorted((a, b) -> b.zahl().compareTo(a.zahl())).toList()
                : werte;
        String einheit = werte.getFirst().einheit();
        return new Rechnung(
                schreibe(ergebnis, einheit),
                reihenfolge.stream()
                        .map(wert -> schreibe(wert.zahl(), einheit))
                        .collect(Collectors.joining(art == Art.SUMME ? " + " : " − ")));
    }

    private static String einheit(@Nullable String einheit) {
        return einheit == null ? "" : einheit.matches("(?i)€|euro|eur") ? "EUR" : einheit;
    }

    private static String schreibe(BigDecimal zahl, String einheit) {
        NumberFormat format = NumberFormat.getNumberInstance(Locale.GERMANY);
        format.setMinimumFractionDigits(Math.max(0, zahl.scale()));
        format.setMaximumFractionDigits(Math.max(0, zahl.scale()));
        return (format.format(zahl) + " " + einheit).strip();
    }
}
