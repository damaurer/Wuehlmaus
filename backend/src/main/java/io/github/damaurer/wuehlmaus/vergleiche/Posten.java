package io.github.damaurer.wuehlmaus.vergleiche;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Eine Zeile einer Abrechnung, die aus einer Bezeichnung und einem Wert besteht.
 *
 * @param schluessel die Bezeichnung ohne alles, was von Jahr zu Jahr anders ist
 * @param name wie sie im Dokument heißt, ohne Jahreszahl
 * @param einheit {@code EUR}, {@code kWh}, {@code MWh}, {@code m³} oder {@code l}
 * @param anfang Stelle des Werts im Text der Seite, bis {@code ende}
 */
record Posten(
        String schluessel, String name, Art art, BigDecimal wert, String einheit, int seite, int anfang, int ende) {

    enum Art {
        /** Was alles zusammen kostet, das Genaueste zuerst */
        GESAMT,
        SUMME,
        EINZELN,
        /** Was schon gezahlt oder noch offen ist. Das sagt nichts über die Kosten */
        VERRECHNUNG
    }

    static final String EURO = "EUR";

    private static final int NAME_HOECHSTENS = 70;
    private static final int WOERTER_HOECHSTENS = 8;

    /** Ohne Einheit zählt nur, was zwei Stellen hinter dem Komma hat. */
    private static final Pattern WERT = Pattern.compile(
            "(?<![\\d.,])(?<zahl>-?(?:\\d{1,3}(?:\\.\\d{3})+|\\d{1,7})(?<cent>,\\d{1,2})?)(?![\\d.]|,\\d)"
                    + "(?:\\s?(?<einheit>€|EUR|Euro|kWh|MWh|m³|m3|cbm|Liter)(?![\\p{L}\\d]))?(?!\\s?(?:%|ct|cent))",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern PREIS_JE = Pattern.compile(
            "\\d[\\d.,]*\\s?(?:cent|ct|€|eur)(?:\\s?(?:/|je|pro)\\s?(?:kwh|m³|m3|tag|monat|jahr))?",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern WERT_MIT_EINHEIT = Pattern.compile(
            "-?\\d[\\d.,]*\\s?(?:€|EUR|Euro|kWh|MWh|m³|m3|cbm|Liter)(?!\\p{L})", Pattern.CASE_INSENSITIVE);
    private static final Pattern TAG = Pattern.compile("\\d{1,2}\\.\\s?\\d{1,2}\\.(?:\\s?\\d{2,4})?");
    private static final Pattern BRUCHZAHL = Pattern.compile("\\d+(?:[.,]\\d+)+\\s?(?:%|kWh|m²|m³)?");
    private static final Pattern JAHR = Pattern.compile("(?<!\\d)(?:19|20)\\d\\d(?!\\d)");
    private static final Pattern LOSES =
            Pattern.compile("(?<![\\p{L}\\d])(?:\\p{Ll}|[^\\p{L}\\d\\s(])(?![\\p{L}\\d(])");
    private static final Pattern RAND = Pattern.compile("^[^\\p{L}\\d]+|[^\\p{L}\\d)]+$");

    private static final Pattern VERRECHNUNG = muster("abschl[aä]g|vorauszahl|nachzahl|guthaben|erstatt|überzahl"
            + "|rest(?:betrag|forderung)|zahlbetrag|zu zahlen|verbleib|gezahlt|geleistet|zahlungen|abzüglich|steuerabzug"
            + "|mwst|mehrwertsteuer|umsatzsteuer|selbstbeteilig|(?:versicherungs|deckungs)summe");
    private static final Pattern GESAMT = muster("rechnungsbetrag|gesamt(?:betrag|kosten|summe)|endbetrag|bruttobetrag"
            + "|jahresb(?:eitrag|etrag)|anteil gesamt|gesamtanteil|festgesetzt werden");
    private static final Pattern SUMME = muster("summe|gesamt|insgesamt|total");
    private static final Pattern NETTO = muster("netto|ohne umsatzsteuer");
    private static final Pattern KEINER = muster("vorjahr|kaution|konto|iban|telefon|bankverbindung");

    /** Bescheide der Finanzämter nennen in der ersten Spalte die Steuer und dahinter die Zuschläge. */
    enum Spalte {
        ERSTE,
        LETZTE
    }

    /** Was mehrmals mit verschiedenen Werten dasteht, fehlt: Es lässt sich nicht zuordnen. */
    static Map<String, Posten> lies(List<String> seiten, Spalte spalte) {
        Map<String, Posten> ergebnis = new LinkedHashMap<>();
        Set<String> mehrdeutig = new HashSet<>();
        for (int i = 0; i < seiten.size(); i++) {
            for (Posten einer : liesSeite(seiten.get(i), i + 1, spalte)) {
                Posten bisher = ergebnis.putIfAbsent(einer.schluessel(), einer);
                if (bisher != null && bisher.wert().compareTo(einer.wert()) != 0) {
                    mehrdeutig.add(einer.schluessel());
                }
            }
        }
        ergebnis.keySet().removeAll(mehrdeutig);
        return ergebnis;
    }

    private static List<Posten> liesSeite(String text, int seite, Spalte spalte) {
        List<Posten> ergebnis = new ArrayList<>();
        int anfang = 0;
        for (String zeile : text.split("\n", -1)) {
            lies(zeile, anfang, seite, spalte, ergebnis);
            anfang += zeile.length() + 1;
        }
        return ergebnis;
    }

    private static void lies(String zeile, int beginn, int seite, Spalte spalte, List<Posten> ergebnis) {
        List<MatchResult> werte = WERT.matcher(zeile)
                .results()
                .filter(treffer -> treffer.group("einheit") != null
                        || treffer.group("cent") != null
                                && treffer.group("cent").length() == 3)
                .toList();
        if (werte.isEmpty() || !zeile.substring(werte.getLast().end()).matches("\\s*-?[^\\p{L}\\d.]{0,3}")) {
            return;
        }
        MatchResult wert = spalte == Spalte.ERSTE ? werte.getFirst() : werte.getLast();
        String name = name(zeile.substring(0, wert.start()));
        String schluessel = name.toLowerCase(Locale.GERMAN).replaceAll("[^\\p{L}\\d]", "");
        if (schluessel.replaceAll("\\d", "").length() < 3
                || name.length() > NAME_HOECHSTENS
                || name.split(" ").length > WOERTER_HOECHSTENS
                || KEINER.matcher(name).find()) {
            return;
        }
        String einheit = einheit(wert.group("einheit"));
        BigDecimal zahl = new BigDecimal(wert.group("zahl").replace(".", "").replace(',', '.'));
        boolean minusDahinter = zeile.startsWith("-", wert.end());
        ergebnis.add(new Posten(
                schluessel + " " + einheit,
                name,
                art(name, einheit),
                minusDahinter ? zahl.negate() : zahl,
                einheit,
                seite,
                beginn + wert.start(),
                beginn + wert.end()));
    }

    private static String name(String davor) {
        String name = davor.replace('|', ' ');
        for (Pattern weg : List.of(TAG, PREIS_JE, WERT_MIT_EINHEIT, BRUCHZAHL, JAHR, LOSES)) {
            name = weg.matcher(name).replaceAll(" ");
        }
        return RAND.matcher(name.replaceAll("\\s+", " ").replace(" ,", ",").strip())
                .replaceAll("");
    }

    private static String einheit(@Nullable String gelesen) {
        if (gelesen == null) {
            return EURO;
        }
        return switch (gelesen.toLowerCase(Locale.ROOT)) {
            case "kwh" -> "kWh";
            case "mwh" -> "MWh";
            case "m³", "m3", "cbm" -> "m³";
            case "liter" -> "l";
            default -> EURO;
        };
    }

    private static Art art(String name, String einheit) {
        if (VERRECHNUNG.matcher(name).find()) {
            return Art.VERRECHNUNG;
        }
        if (!einheit.equals(EURO) || NETTO.matcher(name).find()) {
            return Art.EINZELN;
        }
        return GESAMT.matcher(name).find() ? Art.GESAMT : SUMME.matcher(name).find() ? Art.SUMME : Art.EINZELN;
    }

    private static Pattern muster(String ausdruck) {
        return Pattern.compile(ausdruck, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }
}
