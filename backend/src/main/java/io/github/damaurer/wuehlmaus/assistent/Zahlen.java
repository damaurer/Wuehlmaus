package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.suche.Suche.Marke;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Nummern, Beträge und Daten in einem Text, unabhängig von der Schreibweise: „24. Oktober 2025“ ist
 * dasselbe wie „24.10.2025“, „1234,5 €“ dasselbe wie „1.234,50 EUR“.
 *
 * <p>Einzelne Ziffern ohne Währung zählen nicht, dahinter stecken meist Aufzählungen.
 */
final class Zahlen {

    private static final List<String> MONATE =
            List.of("jan", "feb", "mär", "apr", "mai", "jun", "jul", "aug", "sep", "okt", "nov", "dez");

    private static final String MONAT = "(?<monat>jan(?:uar)?|feb(?:ruar)?|märz?|apr(?:il)?|mai|juni?|juli?"
            + "|aug(?:ust)?|sept?(?:ember)?|okt(?:ober)?|nov(?:ember)?|dez(?:ember)?)(?!\\p{L})\\.?";

    private static final Pattern DATUM = muster("(?<![\\d.,/-])(?:"
            + "(?<jahr1>\\d{4})-(?<monat1>\\d{2})-(?<tag1>\\d{2})(?![\\d-])"
            + "|(?<tag2>\\d{1,2})\\.\\s?(?<monat2>\\d{1,2})\\.(?:\\s?(?<jahr2>\\d{4}|\\d{2}(?![\\d.,])))?(?!\\d)"
            + "|(?<monat3>\\d{1,2})[/.](?<jahr3>(?:19|20)\\d{2})(?![\\d/.,-]\\d|\\d)"
            + "|(?:(?<tag4>\\d{1,2})\\.?\\s)?(?<![\\p{L}])" + MONAT + "(?:\\s(?<jahr4>\\d{4})(?!\\d))?)");

    private static final Pattern UHRZEIT = muster(
            "(?<![\\d.,:])(\\d{1,2})(?:[:.](\\d{2}))?(?=\\s?Uhr)|" + "(?<![\\d.,:])(\\d{1,2}):(\\d{2})(?![\\d:])");

    /** Eine Zahl, wie sie in Texten allein steht. Dahinter darf ohne Leerzeichen eine Einheit kommen. */
    private static final Pattern ZAHL = muster(
            "(?<![\\p{L}\\d.,/-])-?(\\d{1,3}(?:\\.\\d{3})+(?:,\\d+)?|\\d+(?:[,.]\\d+)?)" + "(?![\\d/]|[.,-]\\d)");

    private static final String TEIL = "(?:\\p{Lu}+[/-])*[\\p{L}\\d]*\\d[\\p{L}\\d]*(?:[.,/-][\\p{L}\\d]+)*";

    /** Zusammenhängende Teile mit Ziffern, zum Beispiel eine IBAN mit Leerzeichen. */
    private static final Pattern NUMMER = Pattern.compile(TEIL + "(?: (?:\\p{Lu} (?=\\d))?" + TEIL + ")*");

    private static final Pattern WAEHRUNG = muster("\\s?(?:€|%|EUR|Euro|Cent)");

    /** Ab so vielen Teilen ist es eine lange Nummer, die nur als Ganzes stimmen kann. */
    private static final int LANGE_NUMMER = 4;

    private static final Map<String, BigDecimal> ZAHLWOERTER =
            Map.of("zehn", BigDecimal.TEN, "elf", BigDecimal.valueOf(11), "zwölf", BigDecimal.valueOf(12));

    private final String text;
    /** Tag, Monat und Jahr und jede kürzere Angabe daraus. */
    private final Set<String> daten = new HashSet<>();

    private final Set<String> uhrzeiten = new HashSet<>();
    private final Set<BigDecimal> werte = new HashSet<>();

    /** Liest einen Text, mit dem sich danach Antworten vergleichen lassen. */
    Zahlen(String text) {
        this.text = text;
        Matcher datum = DATUM.matcher(text);
        while (datum.find()) {
            Datum d = Datum.aus(datum);
            daten.addAll(d.angaben());
            if (d.jahr() != null) {
                werte.add(new BigDecimal(d.jahr()));
            }
        }
        Matcher uhrzeit = UHRZEIT.matcher(text);
        while (uhrzeit.find()) {
            uhrzeiten.add(uhrzeit(uhrzeit));
        }
        Matcher zahl = ZAHL.matcher(text);
        while (zahl.find()) {
            werte.add(wert(zahl.group(1)));
        }
        String klein = text.toLowerCase(Locale.GERMAN);
        ZAHLWOERTER.forEach((wort, wert) -> {
            if (Pattern.compile("(?<!\\p{L})" + wort + "(?!\\p{L})")
                    .matcher(klein)
                    .find()) {
                werte.add(wert);
            }
        });
    }

    /** Wo in der Antwort Nummern, Beträge und Daten stehen, die es hier nicht gibt. */
    List<Marke> fehlende(String antwort) {
        return angaben(antwort).stream()
                .filter(angabe -> !kennt(antwort.substring(angabe.anfang(), angabe.ende())))
                .toList();
    }

    /**
     * Alle Nummern, Beträge und Daten in einer Antwort, in ihrer Reihenfolge. Was mit Leerzeichen getrennt ist,
     * gehört nur zusammen, wenn es hier so vorkommt oder viele Teile hat wie eine IBAN.
     */
    List<Marke> angaben(String antwort) {
        List<Marke> ergebnis = new ArrayList<>();
        // Was schon erkannt ist, wird durch gleich viele andere Zeichen ersetzt, damit die Stellen stimmen.
        String rest = Quellen.MUSTER
                .matcher(antwort)
                .replaceAll(z -> ";".repeat(z.group().length()));
        for (Pattern muster : List.of(DATUM, UHRZEIT)) {
            Matcher treffer = muster.matcher(rest);
            while (treffer.find()) {
                // „Im Oktober“ allein ist keine Angabe, die sich vergleichen ließe.
                if (treffer.group().chars().anyMatch(Character::isDigit)) {
                    ergebnis.add(new Marke(treffer.start(), treffer.end()));
                }
            }
            rest = muster.matcher(rest).replaceAll(z -> ";".repeat(z.group().length()));
        }
        Matcher nummer = NUMMER.matcher(rest);
        while (nummer.find()) {
            String[] teile = nummer.group().split(" ");
            if (teile.length >= LANGE_NUMMER || teile.length > 1 && kennt(nummer.group())) {
                ergebnis.add(new Marke(nummer.start(), nummer.end()));
                continue;
            }
            int anfang = nummer.start();
            for (String teil : teile) {
                int ende = anfang + teil.length();
                if (teil.matches("\\d")
                        ? WAEHRUNG.matcher(rest).region(ende, rest.length()).lookingAt()
                        : teil.length() > 1) {
                    ergebnis.add(new Marke(anfang, ende));
                }
                anfang = ende + 1;
            }
        }
        ergebnis.sort((a, b) -> Integer.compare(a.anfang(), b.anfang()));
        return ergebnis;
    }

    private boolean kennt(String angabe) {
        Matcher datum = DATUM.matcher(angabe);
        if (datum.matches()) {
            return daten.contains(Datum.aus(datum).genau());
        }
        Matcher uhrzeit = UHRZEIT.matcher(angabe + " Uhr");
        if (angabe.contains(":") && uhrzeit.lookingAt()) {
            return uhrzeiten.contains(uhrzeit(uhrzeit));
        }
        Matcher zahl = ZAHL.matcher(angabe);
        if (zahl.matches() && werte.contains(wert(zahl.group(1)))) {
            return true;
        }
        String zeichen = angabe.replaceAll("[^\\p{L}\\d]", "");
        if (zeichen.matches("\\d{1,5}")) {
            // Eine kurze Zahl muss als Zahl vorkommen: 471 gibt es nicht, nur weil irgendwo 4711 steht.
            return uhrzeiten.stream().anyMatch(zeit -> zeit.equals(angabe + ":00"));
        }
        String mitLuecken = zeichen.chars()
                .mapToObj(z -> Pattern.quote(Character.toString(z)))
                .collect(Collectors.joining("[^\\p{L}\\d]{0,3}"));
        return muster("(?<![\\p{L}\\d])" + mitLuecken + "(?![\\p{L}\\d])")
                .matcher(text)
                .find();
    }

    private static String uhrzeit(Matcher treffer) {
        String stunde = treffer.group(1) == null ? treffer.group(3) : treffer.group(1);
        String minute = treffer.group(1) == null ? treffer.group(4) : treffer.group(2);
        return Integer.parseInt(stunde) + ":" + (minute == null ? "00" : minute);
    }

    private static BigDecimal wert(String zahl) {
        boolean deutsch = zahl.contains(",") || zahl.matches("\\d{1,3}(\\.\\d{3})+");
        return new BigDecimal(deutsch ? zahl.replace(".", "").replace(',', '.') : zahl).stripTrailingZeros();
    }

    private static Pattern muster(String muster) {
        return Pattern.compile(muster, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    /** Was fehlt, ist {@code null}. */
    private record Datum(Integer tag, int monat, Integer jahr) {

        static Datum aus(Matcher treffer) {
            String name = treffer.group("monat");
            Integer monat = name == null
                    ? erste(treffer, "monat1", "monat2", "monat3")
                    : Integer.valueOf(
                            MONATE.indexOf(name.toLowerCase(Locale.GERMAN).substring(0, 3)) + 1);
            Integer jahr = erste(treffer, "jahr1", "jahr2", "jahr3", "jahr4");
            if (jahr != null && jahr < 100) {
                jahr += 2000;
            }
            return new Datum(erste(treffer, "tag1", "tag2", "tag4"), monat, jahr);
        }

        private static Integer erste(Matcher treffer, String... gruppen) {
            for (String gruppe : gruppen) {
                if (treffer.group(gruppe) != null) {
                    return Integer.valueOf(treffer.group(gruppe));
                }
            }
            return null;
        }

        String genau() {
            return tag + "." + monat + "." + jahr;
        }

        Set<String> angaben() {
            return Set.copyOf(
                    List.of(genau(), new Datum(null, monat, jahr).genau(), new Datum(tag, monat, null).genau()));
        }
    }
}
