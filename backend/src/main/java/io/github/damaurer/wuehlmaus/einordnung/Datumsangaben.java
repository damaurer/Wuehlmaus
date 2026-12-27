package io.github.damaurer.wuehlmaus.einordnung;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

/** Welche Tage in einem Text stehen, egal in welcher Schreibweise. */
public final class Datumsangaben {

    private static final List<String> MONATE =
            List.of("jan", "feb", "mär", "apr", "mai", "jun", "jul", "aug", "sep", "okt", "nov", "dez");

    private static final Pattern ZIFFERN =
            Pattern.compile("(?<!\\d)(\\d{1,2})[./-]\\s?(\\d{1,2})[./-]\\s?(\\d{4}|\\d{2})(?!\\d)");
    private static final Pattern JAHR_ZUERST = Pattern.compile("(?<!\\d)(\\d{4})-(\\d{2})-(\\d{2})(?!\\d)");
    private static final Pattern MIT_MONAT = Pattern.compile(
            "(?<!\\d)(\\d{1,2})\\.?\\s*(jan|feb|mär|mae|mrz|apr|mai|jun|jul|aug|sep|okt|nov|dez)\\p{L}*\\.?\\s*(\\d{4})(?!\\d)");

    private Datumsangaben() {}

    public static Set<LocalDate> in(String text) {
        String klein = text.toLowerCase(Locale.GERMAN);
        Set<LocalDate> tage = new HashSet<>();
        ZIFFERN.matcher(klein).results().forEach(t -> ergaenze(tage, zahl(t, 3), zahl(t, 2), zahl(t, 1)));
        JAHR_ZUERST.matcher(klein).results().forEach(t -> ergaenze(tage, zahl(t, 1), zahl(t, 2), zahl(t, 3)));
        MIT_MONAT.matcher(klein).results().forEach(t -> {
            String monat = t.group(2).replace("mae", "mär").replace("mrz", "mär");
            ergaenze(tage, zahl(t, 3), MONATE.indexOf(monat) + 1, zahl(t, 1));
        });
        return tage;
    }

    private static int zahl(MatchResult treffer, int gruppe) {
        return Integer.parseInt(treffer.group(gruppe));
    }

    private static void ergaenze(Set<LocalDate> tage, int jahr, int monat, int tag) {
        try {
            // Zweistellige Jahre auf Kassenbons sind immer aus diesem Jahrhundert.
            tage.add(LocalDate.of(jahr < 100 ? 2000 + jahr : jahr, monat, tag));
        } catch (DateTimeException e) {
            // Sieht nur so aus, etwa eine Telefonnummer.
        }
    }
}
