package io.github.damaurer.wuehlmaus.testsatz;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Vergleicht Angaben unabhängig von der Schreibweise: „24. Oktober 2025“ und „24.10.2025“ sind gleich,
 * ebenso „1.234,50 EUR“ und „1234,5 €“.
 */
public final class Vergleich {

    private static final List<String> MONATE = List.of(
            "januar",
            "februar",
            "märz",
            "april",
            "mai",
            "juni",
            "juli",
            "august",
            "september",
            "oktober",
            "november",
            "dezember");
    private static final Pattern MONATSNAME =
            Pattern.compile("(?:(\\d{1,2})\\.? )?(" + String.join("|", MONATE) + ") (\\d{4})");
    private static final Pattern DATUM =
            Pattern.compile("(?<![\\d.])(\\d{1,2})\\.\\s?(\\d{1,2})\\.\\s?(\\d{4}|\\d{2}(?![.,]\\d))(?!\\d)");
    private static final Pattern ISO = Pattern.compile("(?<![\\d-])(\\d{4})-(\\d{2})-(\\d{2})(?![\\d-])");
    private static final Pattern MONAT = Pattern.compile("(?<![\\d./-])(\\d{1,2})/(\\d{4})(?!\\d)");
    private static final Pattern ZAHL = Pattern.compile(
            "(?<![\\p{L}\\d.,/-])-?(\\d{1,3}(?:\\.\\d{3})+(?:,\\d+)?|\\d+(?:[,.]\\d+)?)(?![\\p{L}\\d/]|[.,-]\\d)");
    /** Zusammenhängende Teile mit Ziffern, zum Beispiel eine IBAN mit Leerzeichen. */
    private static final Pattern NUMMER = Pattern.compile(
            "[\\p{L}\\d]*\\d[\\p{L}\\d]*(?:[.,/-][\\p{L}\\d]+)*(?: (?:[\\p{L}\\d]*\\d[\\p{L}\\d]*)(?:[.,/-][\\p{L}\\d]+)*)*");

    /** Ab so vielen Teilen ist es eine lange Nummer, die nur als Ganzes stimmen kann. */
    private static final int LANGE_NUMMER = 4;

    private Vergleich() {}

    /** @param erwartet eine Angabe, oder mehrere gleichwertige, getrennt durch „|“ */
    public static boolean enthaelt(String text, String erwartet) {
        return Arrays.stream(erwartet.split("\\|")).anyMatch(angabe -> enthaeltAngabe(text, angabe.strip()));
    }

    private static boolean enthaeltAngabe(String text, String angabe) {
        Set<String> daten = daten(angabe);
        if (!daten.isEmpty()) {
            return daten(text).containsAll(daten);
        }
        Set<BigDecimal> zahlen = zahlen(angabe);
        String wert = angabe.replaceFirst(" (EUR|kWh)$", "");
        if (!zahlen.isEmpty() && wert.matches("-?[\\d.,]+")) {
            return zahlen(text).containsAll(zahlen)
                    || langeZiffernfolge(wert) && kern(text).contains(wert);
        }
        return kern(text).contains(kern(angabe));
    }

    /**
     * Nummern, Beträge und Daten, die der Text nennt, obwohl sie in {@code belege} nicht stehen. Zahlen
     * mit höchstens zwei Stellen zählen nicht, dahinter stecken meist Aufzählungen.
     */
    public static Set<String> unbelegt(String text, String belege) {
        Set<String> ergebnis = new TreeSet<>(daten(text));
        ergebnis.removeAll(daten(belege));
        String kern = kern(belege);
        Set<BigDecimal> zahlen = zahlen(belege);
        Matcher nummern = NUMMER.matcher(ohneDaten(text));
        while (nummern.find()) {
            String nummer = nummern.group();
            if (belegt(nummer, kern, zahlen)) {
                continue;
            }
            String[] teile = nummer.split(" ");
            if (teile.length >= LANGE_NUMMER) {
                ergebnis.add(nummer);
                continue;
            }
            Arrays.stream(teile).filter(teil -> !belegt(teil, kern, zahlen)).forEach(ergebnis::add);
        }
        return ergebnis;
    }

    private static boolean belegt(String nummer, String kern, Set<BigDecimal> zahlen) {
        if (nummer.matches("\\d{1,2}")) {
            return true;
        }
        // Eine kurze Zahl muss als Zahl vorkommen: 471 ist nicht belegt, nur weil irgendwo 4711 steht.
        return nummer.matches("[\\d.,]+")
                ? zahlen.containsAll(zahlen(nummer)) || langeZiffernfolge(nummer) && kern.contains(nummer)
                : kern.contains(kern(nummer));
    }

    /** Zum Beispiel eine Kundennummer, die mal mit und mal ohne Leerzeichen geschrieben wird. */
    private static boolean langeZiffernfolge(String wert) {
        return wert.matches("\\d{6,}");
    }

    /** Daten als 2025-10-24, Monate als 2025-10. */
    static Set<String> daten(String text) {
        Set<String> daten = new HashSet<>();
        String einheitlich = mitZahlen(text);
        DATUM.matcher(einheitlich).results().forEach(d -> daten.add(tag(d.group(3), d.group(2), d.group(1))));
        ISO.matcher(einheitlich).results().forEach(d -> daten.add(d.group()));
        MONAT.matcher(einheitlich).results().forEach(d -> daten.add(tag(d.group(2), d.group(1), null)));
        return daten;
    }

    private static String ohneDaten(String text) {
        String rest = mitZahlen(text);
        for (Pattern muster : List.of(DATUM, ISO, MONAT)) {
            rest = muster.matcher(rest).replaceAll(";");
        }
        return rest;
    }

    private static Set<BigDecimal> zahlen(String text) {
        Set<BigDecimal> zahlen = new HashSet<>();
        ZAHL.matcher(ohneDaten(text)).results().map(MatchResult::group).forEach(zahl -> {
            String ohneVorzeichen = zahl.replace("-", "");
            boolean deutsch = zahl.contains(",") || ohneVorzeichen.matches("\\d{1,3}(\\.\\d{3})+");
            zahlen.add(new BigDecimal(deutsch ? ohneVorzeichen.replace(".", "").replace(',', '.') : ohneVorzeichen)
                    .stripTrailingZeros());
        });
        return zahlen;
    }

    private static String mitZahlen(String text) {
        return MONATSNAME.matcher(text.toLowerCase(Locale.GERMAN)).replaceAll(d -> {
            int monat = MONATE.indexOf(d.group(2)) + 1;
            return d.group(1) == null
                    ? "%02d/%s".formatted(monat, d.group(3))
                    : "%s.%02d.%s".formatted(d.group(1), monat, d.group(3));
        });
    }

    private static String tag(String jahr, String monat, String tag) {
        String ergebnis = "%s-%02d".formatted(jahr.length() == 2 ? "20" + jahr : jahr, Integer.parseInt(monat));
        return tag == null ? ergebnis : ergebnis + "-%02d".formatted(Integer.parseInt(tag));
    }

    /** Nur Buchstaben und Ziffern, klein geschrieben. */
    static String kern(String text) {
        return text.toLowerCase(Locale.GERMAN).replaceAll("[^\\p{L}\\d]", "");
    }
}
