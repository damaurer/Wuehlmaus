package io.github.damaurer.wuehlmaus.fakten;

import static java.util.function.Predicate.not;

import io.github.damaurer.wuehlmaus.einordnung.Haushalt;
import io.github.damaurer.wuehlmaus.einordnung.Haushalt.Person;
import io.github.damaurer.wuehlmaus.fakten.Fakt.Zugehoerigkeit;
import io.github.damaurer.wuehlmaus.fakten.Pruefung.Ergebnis;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Findet mit festen Mustern Anschrift und Geburtsdatum der Personen im Haushalt. Beides zählt nur, wenn der ganze Name
 * direkt dabeisteht. Sonst wäre es vielleicht die Anschrift des Absenders oder der Geburtstag eines Kindes.
 */
final class Personenangaben {

    /** Zum Beispiel „Ahornweg 7“, „Straße des 17. Juni 135 a“ oder „Am Markt 3-5“, keine zwei Spalten nebeneinander */
    private static final Pattern STRASSE = Pattern.compile(
            "(?!.* {2})\\p{Lu}[\\p{L}\\d.' -]{2,50} \\d{1,4} ?[a-zA-Z]?" + "(?: ?[-/+] ?\\d{1,4} ?[a-zA-Z]?)?");

    private static final Pattern ORT = Pattern.compile("(?:D ?- ?)?\\d{5} \\p{Lu}[\\p{L}.()/ -]{1,50}");

    /** Zwischen Name und Straße, zum Beispiel ein zweiter Name */
    private static final int ZEILEN_NAMEN = 2;

    private static final int WOERTER_NAME = 8;

    private static final Pattern GEBOREN = Pattern.compile("(?iu)(?<!\\p{L})(?:geburtsdatum|geburtstag|geboren|geb\\.)"
            + "(?: am)?[ \\t]*:?\\s{0,10}(?<tag>\\d{1,2}\\.\\s?(?:\\d{1,2}\\.\\s?|\\p{L}{3,9}\\.?\\s)\\d{4})(?!\\d)");

    private static final int ALTER_HOECHSTENS = 120;

    private record Zeile(int anfang, String text) {

        int ende() {
            return anfang + text.length();
        }
    }

    private Personenangaben() {}

    static Ergebnis in(List<Seite> seiten, Haushalt haushalt, LocalDate heute) {
        List<Fakt> fakten = new ArrayList<>();
        Map<Fakt, Zugehoerigkeit> wem = new HashMap<>();
        for (Seite seite : seiten) {
            String text = seite.lesbar();
            anschriften(seite.nr(), text, haushalt, fakten, wem);
            geburtsdaten(seite.nr(), text, haushalt, heute, fakten, wem);
        }
        return new Ergebnis(fakten, wem);
    }

    private static void anschriften(
            int seite, String text, Haushalt haushalt, List<Fakt> fakten, Map<Fakt, Zugehoerigkeit> wem) {
        List<Zeile> zeilen = zeilen(text);
        for (int i = 1; i + 1 < zeilen.size(); i++) {
            Zeile strasse = zeilen.get(i);
            Zeile ort = zeilen.get(i + 1);
            if (!STRASSE.matcher(strasse.text()).matches()
                    || !ORT.matcher(ort.text()).matches()) {
                continue;
            }
            List<Person> personen = new ArrayList<>();
            for (int davor = i - 1; davor >= Math.max(0, i - ZEILEN_NAMEN); davor--) {
                String name = zeilen.get(davor).text();
                List<Person> genannte =
                        name.split("\\s+").length > WOERTER_NAME ? List.of() : haushalt.mitVollemNamen(name);
                if (genannte.isEmpty()) {
                    break;
                }
                genannte.stream().filter(not(personen::contains)).forEach(personen::add);
            }
            if (personen.isEmpty()) {
                continue;
            }
            String wert = text.substring(strasse.anfang(), ort.ende());
            ergaenze(
                    new Fakt(
                            seite,
                            strasse.anfang(),
                            ort.ende(),
                            Faktart.ANSCHRIFT,
                            null,
                            wert,
                            Werte.anschrift(wert),
                            null,
                            null),
                    // Stehen mehrere da, gilt sie für alle, denen das Dokument gehört.
                    personen.size() == 1 ? personen.getFirst() : null,
                    fakten,
                    wem);
        }
    }

    private static void geburtsdaten(
            int seite,
            String text,
            Haushalt haushalt,
            LocalDate heute,
            List<Fakt> fakten,
            Map<Fakt, Zugehoerigkeit> wem) {
        Matcher treffer = GEBOREN.matcher(text);
        while (treffer.find()) {
            String wert = treffer.group("tag");
            Optional<String> tag = Werte.datum(wert)
                    .filter(datum -> datum.length() == 10)
                    .filter(datum -> !LocalDate.parse(datum).isAfter(heute)
                            && LocalDate.parse(datum).isAfter(heute.minusYears(ALTER_HOECHSTENS)));
            String name = davor(text, treffer.start());
            List<Person> personen = haushalt.mitVollemNamen(name);
            // „Mira Beispiel für ihr Kind Lina, geboren am“: Der Name muss direkt davor enden.
            boolean direktDavor =
                    haushalt.mitVollemNamen(name.replaceFirst("\\S+\\s*$", "")).isEmpty();
            if (tag.isPresent() && personen.size() == 1 && direktDavor) {
                ergaenze(
                        new Fakt(
                                seite,
                                treffer.start("tag"),
                                treffer.end("tag"),
                                Faktart.GEBURTSDATUM,
                                null,
                                wert,
                                tag.get(),
                                null,
                                null),
                        personen.getFirst(),
                        fakten,
                        wem);
            }
        }
    }

    /** Was in derselben Zeile davorsteht. Ist das nichts, die Zeile darüber. */
    private static String davor(String text, int stelle) {
        String zeile = text.substring(text.lastIndexOf('\n', stelle - 1) + 1, stelle);
        if (!zeile.isBlank()) {
            // „Versicherter: Jonas Beispiel | geboren am“: Beschriftungen und andere Spalten zählen nicht.
            String[] teile = zeile.strip().split("[ \\t|,;(:]*[|,;(:][ \\t|,;(:]*|\\s{2,}");
            return teile.length == 0 ? "" : teile[teile.length - 1];
        }
        return text.substring(0, stelle)
                .lines()
                .filter(not(String::isBlank))
                .reduce((erste, letzte) -> letzte)
                .orElse("");
    }

    /** Dieselbe Angabe steht oft mehrmals da. Gehört sie dabei verschiedenen, gilt sie für alle Besitzer. */
    private static void ergaenze(Fakt fakt, @Nullable Person person, List<Fakt> fakten, Map<Fakt, Zugehoerigkeit> wem) {
        Fakt schonDa = fakten.stream()
                .filter(andere ->
                        andere.art() == fakt.art() && andere.vergleichswert().equals(fakt.vergleichswert()))
                .findFirst()
                .orElse(null);
        if (schonDa == null) {
            fakten.add(fakt);
            if (person != null) {
                wem.put(fakt, new Zugehoerigkeit(false, person.id()));
            }
        } else if (wem.containsKey(schonDa)
                && (person == null || !person.id().equals(wem.get(schonDa).person()))) {
            wem.remove(schonDa);
        }
    }

    /** Ohne Leerzeichen am Rand und ohne leere Zeilen. */
    private static List<Zeile> zeilen(String text) {
        List<Zeile> zeilen = new ArrayList<>();
        Matcher treffer = Pattern.compile("[^\\s](?:[^\\n]*[^\\s])?").matcher(text);
        while (treffer.find()) {
            zeilen.add(new Zeile(treffer.start(), treffer.group()));
        }
        return zeilen;
    }
}
