package io.github.damaurer.wuehlmaus.fakten;

import java.math.BigInteger;
import java.util.Map;
import java.util.stream.Collectors;

/** Rechnet nach, ob eine Nummer richtig abgeschrieben sein kann. */
public final class Pruefziffern {

    /** Länge einer IBAN je Land, alle Länder des Zahlungsraums SEPA. */
    static final Map<String, Integer> IBAN_LAENGEN = Map.ofEntries(
            Map.entry("AD", 24),
            Map.entry("AL", 28),
            Map.entry("AT", 20),
            Map.entry("BE", 16),
            Map.entry("BG", 22),
            Map.entry("CH", 21),
            Map.entry("CY", 28),
            Map.entry("CZ", 24),
            Map.entry("DE", 22),
            Map.entry("DK", 18),
            Map.entry("EE", 20),
            Map.entry("ES", 24),
            Map.entry("FI", 18),
            Map.entry("FR", 27),
            Map.entry("GB", 22),
            Map.entry("GI", 23),
            Map.entry("GR", 27),
            Map.entry("HR", 21),
            Map.entry("HU", 28),
            Map.entry("IE", 22),
            Map.entry("IS", 26),
            Map.entry("IT", 27),
            Map.entry("LI", 21),
            Map.entry("LT", 20),
            Map.entry("LU", 20),
            Map.entry("LV", 21),
            Map.entry("MC", 27),
            Map.entry("MD", 24),
            Map.entry("ME", 22),
            Map.entry("MK", 19),
            Map.entry("MT", 31),
            Map.entry("NL", 18),
            Map.entry("NO", 15),
            Map.entry("PL", 28),
            Map.entry("PT", 25),
            Map.entry("RO", 24),
            Map.entry("RS", 22),
            Map.entry("SE", 24),
            Map.entry("SI", 19),
            Map.entry("SK", 24),
            Map.entry("SM", 27),
            Map.entry("VA", 22));

    private static final BigInteger SIEBENUNDNEUNZIG = BigInteger.valueOf(97);

    private Pruefziffern() {}

    /** @param iban ohne Leerzeichen, in Großbuchstaben */
    public static boolean iban(String iban) {
        if (!iban.matches("[A-Z]{2}\\d{2}[A-Z0-9]+")
                || iban.length() != IBAN_LAENGEN.getOrDefault(iban.substring(0, 2), 0)) {
            return false;
        }
        String ziffern = (iban.substring(4) + iban.substring(0, 4))
                .chars()
                .mapToObj(z -> String.valueOf(Character.digit(z, 36)))
                .collect(Collectors.joining());
        return new BigInteger(ziffern).mod(SIEBENUNDNEUNZIG).intValue() == 1;
    }

    /**
     * Von den ersten zehn Ziffern kommt genau eine doppelt oder dreifach vor, die elfte ist die Prüfziffer.
     * Echte Nummern beginnen nie mit 0, erfundene zum Testen immer. Beide gelten hier.
     */
    static boolean steuerId(String nummer) {
        if (!nummer.matches("\\d{11}")) {
            return false;
        }
        String vorn = nummer.substring(0, 10);
        long mehrfache =
                vorn.chars().distinct().filter(z -> anzahl(vorn, z) > 1).count();
        if (mehrfache != 1 || vorn.chars().anyMatch(z -> anzahl(vorn, z) > 3)) {
            return false;
        }
        int produkt = 10;
        for (char ziffer : vorn.toCharArray()) {
            int summe = (ziffer - '0' + produkt) % 10;
            produkt = (summe == 0 ? 10 : summe) * 2 % 11;
        }
        return (11 - produkt) % 10 == nummer.charAt(10) - '0';
    }

    private static long anzahl(String text, int zeichen) {
        return text.chars().filter(z -> z == zeichen).count();
    }
}
