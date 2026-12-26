package io.github.damaurer.wuehlmaus.vergleiche;

import static java.util.stream.Collectors.toUnmodifiableSet;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * Worum es in einer Abrechnung oder einem Bescheid geht und für welche Zeit. Daran erkennt die App den Vorgänger. Feste
 * Muster, kein LLM.
 *
 * @param sache die Wörter der Überschrift, die sie von anderen desselben Absenders unterscheiden, zum Beispiel „strom“
 * @param kennungen Nummern wie Vertragskonto oder Kassenzeichen, je Bezeichnung eine
 */
record Abrechnungskopf(Zeitraum zeitraum, Set<String> sache, Map<String, String> kennungen) {

    /** @param bis einschließlich */
    record Zeitraum(LocalDate von, LocalDate bis) {

        int tage() {
            return (int) ChronoUnit.DAYS.between(von, bis) + 1;
        }

        static Zeitraum jahr(int jahr) {
            return new Zeitraum(LocalDate.of(jahr, 1, 1), LocalDate.of(jahr, 12, 31));
        }
    }

    private record Ueberschrift(String zeile, @Nullable Zeitraum zeitraum) {}

    private static final int ZEILE_HOECHSTENS = 90;
    private static final int KENNUNG_MINDESTENS = 4;
    private static final int UMFELD = 45;
    private static final int TAGE_HOECHSTENS = 800;

    private static final Pattern TITEL = muster("(?:rechnung|bescheid)(?!\\p{L})");

    /** Eine einfache Rechnung mit einer Jahreszahl gilt noch nicht für das ganze Jahr. */
    private static final Pattern FUERS_JAHR =
            muster("(?:abrechnung|bescheid|beitragsrechnung|jahresrechnung)(?!\\p{L})");

    private static final Pattern JAHR = Pattern.compile("(?<![\\d./-])(20\\d\\d)(?![\\d/-]|\\.\\d)");
    private static final Pattern KUERZER = muster("quartal|vierteljahr|halbjahr|monat"
            + "|(?<!\\p{L})(?:jan|feb|mär|mrz|apr|mai|jun|jul|aug|sep|okt|nov|dez)\\p{L}{0,6}\\.?\\s20\\d\\d");

    private static final String MONAT = "jan|feb|mär|mrz|apr|mai|jun|jul|aug|sep|okt|nov|dez";
    private static final Pattern SPANNE = muster(tag("1") + "\\s?(?:bis|-|–)(?:\\szum)?\\s?" + tag("2") + "(?!\\d)");
    private static final List<String> MONATE =
            List.of("jan", "feb", "mär", "apr", "mai", "jun", "jul", "aug", "sep", "okt", "nov", "dez");

    private static final Pattern NUTZUNG = muster("nutzung");
    private static final Pattern ZEIT = muster("zeit|periode|vom|abrechn|jahr");

    private static final Pattern KENNUNG =
            muster("(?<!\\p{L})(?<name>vertrag|versicherung|police|mitglied|kasse|buchung"
                    + "|steuer|objekt|kunde|kenn)(?:s|n|sschein)?-?\\s?(?:nummer|nr\\.?|konto|zeichen)[ \\t:|]{1,5}"
                    + "(?<wert>(?-i:[A-Z0-9]{1,8}(?:[ ./-]?[A-Z0-9]{1,12}){0,5}))(?![\\p{L}\\d])");

    /** Sagen nichts darüber, worum es geht. */
    private static final Set<String> OHNE_BEDEUTUNG = Set.of(
            "ihr",
            "ihre",
            "ihren",
            "ihrer",
            "die",
            "der",
            "das",
            "den",
            "dem",
            "des",
            "über",
            "für",
            "und",
            "vom",
            "von",
            "zur",
            "zum",
            "aus",
            "mit",
            "jahr",
            "zeitraum",
            "zeit",
            "nummer",
            "sowie",
            "eine",
            "einen",
            "seite",
            "steuernummer");

    private static final Pattern GRUNDWORT =
            Pattern.compile("(?:schluss|jahres|end|verbrauchs|beitrags)?(?:ab)?(?:rechnung|bescheid)$");
    private static final Pattern VORN = Pattern.compile("^(?:jahres|verbrauchs)(?=\\p{L}{3})");

    /** Ein Bescheid über Vorauszahlungen lässt sich nicht mit dem über das Ergebnis vergleichen. */
    private static final Predicate<String> VORLAEUFIG = wort -> wort.startsWith("vorauszahlung");

    /** Andere Wörter für dasselbe. */
    private static final Map<String, String> GLEICH = Map.of("erdgas", "gas", "nebenkosten", "betriebskosten");

    /**
     * @param text der Anfang des Dokuments
     * @param titel hilft, wenn die Überschrift schlecht gelesen ist
     * @return leer, wenn es keine Abrechnung zu sein scheint oder der Zeitraum nicht feststeht
     */
    static Optional<Abrechnungskopf> lies(String text, String titel) {
        Zeitraum genannt = zeitraum(text);
        return Stream.concat(
                        text.lines()
                                .map(String::strip)
                                .filter(zeile -> zeile.length() <= ZEILE_HOECHSTENS && !zeile.endsWith(".")),
                        Stream.of(titel))
                .filter(zeile -> TITEL.matcher(zeile).find())
                .map(zeile -> new Ueberschrift(zeile, genannt == null ? ganzesJahr(zeile) : genannt))
                .filter(ueberschrift -> ueberschrift.zeitraum() != null)
                .findFirst()
                .map(ueberschrift ->
                        new Abrechnungskopf(ueberschrift.zeitraum(), sache(ueberschrift.zeile()), kennungen(text)));
    }

    /** Ob beide zur selben Reihe gehören können. */
    boolean passtZu(Abrechnungskopf andere) {
        boolean gemeinsameKennung = false;
        for (Map.Entry<String, String> eine : kennungen.entrySet()) {
            String dort = andere.kennungen.get(eine.getKey());
            if (dort != null && !dort.equals(eine.getValue())) {
                return false;
            }
            gemeinsameKennung |= dort != null && !eine.getKey().equals("kunde");
        }
        if (sache.isEmpty() || andere.sache.isEmpty()) {
            return sache.equals(andere.sache) || gemeinsameKennung;
        }
        if (sache.stream().anyMatch(VORLAEUFIG) != andere.sache.stream().anyMatch(VORLAEUFIG)) {
            return false;
        }
        return sache.containsAll(andere.sache) || andere.sache.containsAll(sache);
    }

    private static @Nullable Zeitraum ganzesJahr(String zeile) {
        Matcher jahr = JAHR.matcher(zeile);
        return FUERS_JAHR.matcher(zeile).find() && !KUERZER.matcher(zeile).find() && jahr.find()
                ? Zeitraum.jahr(Integer.parseInt(jahr.group(1)))
                : null;
    }

    /** Wer mitten im Jahr einzieht, dem hilft der Zeitraum der ganzen Abrechnung nicht. Es zählt die eigene Nutzung. */
    private static @Nullable Zeitraum zeitraum(String text) {
        Zeitraum erster = null;
        for (MatchResult treffer : SPANNE.matcher(text).results().toList()) {
            String davor = text.substring(Math.max(0, treffer.start() - UMFELD), treffer.start());
            Zeitraum zeitraum = zeitraum(treffer);
            if (zeitraum == null || !ZEIT.matcher(davor + treffer.group()).find()) {
                continue;
            }
            if (NUTZUNG.matcher(davor).find()) {
                return zeitraum;
            }
            erster = erster == null ? zeitraum : erster;
        }
        return erster;
    }

    private static @Nullable Zeitraum zeitraum(MatchResult treffer) {
        try {
            String jahr2 = treffer.group("jahr2");
            if (jahr2 == null) {
                return null;
            }
            LocalDate bis = tag(treffer, "2", jahreszahl(jahr2));
            String jahr1 = treffer.group("jahr1");
            LocalDate von = tag(treffer, "1", jahr1 == null ? bis.getYear() : jahreszahl(jahr1));
            if (jahr1 == null && von.isAfter(bis)) {
                von = von.minusYears(1);
            }
            Zeitraum zeitraum = new Zeitraum(von, bis);
            return zeitraum.tage() > 1 && zeitraum.tage() <= TAGE_HOECHSTENS ? zeitraum : null;
        } catch (DateTimeException e) {
            // Sieht nur so aus, zum Beispiel eine Uhrzeit.
            return null;
        }
    }

    private static LocalDate tag(MatchResult treffer, String nr, int jahr) {
        String name = treffer.group("name" + nr);
        int monat = name == null
                ? Integer.parseInt(treffer.group("monat" + nr))
                : MONATE.indexOf(name.toLowerCase(Locale.GERMAN).replace("mrz", "mär")) + 1;
        return LocalDate.of(jahr, monat, Integer.parseInt(treffer.group("tag" + nr)));
    }

    private static int jahreszahl(String ziffern) {
        int jahr = Integer.parseInt(ziffern);
        return jahr < 100 ? 2000 + jahr : jahr;
    }

    private static String tag(String nr) {
        return "(?<!\\d)(?<tag" + nr + ">\\d{1,2})\\.\\s?(?:(?<monat" + nr + ">\\d{1,2})\\.|(?<name" + nr + ">" + MONAT
                + ")\\p{L}{0,6}\\.?)(?:\\s?(?<jahr" + nr + ">\\d{4}|\\d{2})(?!\\d))?";
    }

    private static Set<String> sache(String zeile) {
        return Arrays.stream(zeile.toLowerCase(Locale.GERMAN).split("[^\\p{L}]+"))
                .map(wort ->
                        VORN.matcher(GRUNDWORT.matcher(wort).replaceFirst("")).replaceFirst(""))
                .map(wort -> GLEICH.getOrDefault(wort, wort))
                .filter(wort -> wort.length() > 2 && !OHNE_BEDEUTUNG.contains(wort))
                .collect(toUnmodifiableSet());
    }

    /** Stehen unter derselben Bezeichnung zwei verschiedene, ist nicht klar, welche gemeint ist. */
    private static Map<String, String> kennungen(String text) {
        Map<String, String> ergebnis = new HashMap<>();
        Set<String> mehrdeutig = new HashSet<>();
        KENNUNG.matcher(text).results().forEach(treffer -> {
            String name = treffer.group("name").toLowerCase(Locale.GERMAN);
            String zeichen = treffer.group("wert").replaceAll("[^A-Z0-9]", "");
            if (zeichen.length() >= KENNUNG_MINDESTENS
                    && zeichen.chars().anyMatch(Character::isDigit)
                    && !zeichen.equals(ergebnis.computeIfAbsent(name, neu -> zeichen))) {
                mehrdeutig.add(name);
            }
        });
        ergebnis.keySet().removeAll(mehrdeutig);
        return Map.copyOf(ergebnis);
    }

    private static Pattern muster(String ausdruck) {
        return Pattern.compile(ausdruck, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }
}
