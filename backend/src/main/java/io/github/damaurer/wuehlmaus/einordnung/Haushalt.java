package io.github.damaurer.wuehlmaus.einordnung;

import static java.util.function.Predicate.not;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/** Die Personen mit Konto und woran sie in einem Text zu erkennen sind. */
public record Haushalt(List<Person> personen) {

    public record Person(UUID id, String name) {}

    /** Ab dieser Länge darf ein Buchstabe falsch sein. Die Texterkennung verliest sich manchmal. */
    private static final int UNGENAU_AB = 5;

    private static final int UM_DAS_UND = 2;

    /** Zum Beispiel „Herrn Jonas Beispiel, Frau Mira Beispiel“, auch auf zwei Zeilen */
    private static final int WOERTER_ANSCHRIFT = 8;

    private static final Pattern WORTGRENZE = Pattern.compile("[^\\p{L}]+");

    /** Leer, wenn niemand so heißt oder mehrere. */
    Optional<Person> person(String name) {
        List<Person> gleiche = personen.stream()
                .filter(person -> person.name().equalsIgnoreCase(name.strip()))
                .toList();
        return gleiche.size() == 1 ? Optional.of(gleiche.getFirst()) : Optional.empty();
    }

    /** Wen der Text beim Namen nennt. Es zählen nur Teile des Namens, die sonst niemand im Haushalt trägt. */
    public List<Person> genannte(String text) {
        List<String> woerter = WORTGRENZE
                .splitAsStream(text.toLowerCase(Locale.GERMAN))
                .distinct()
                .toList();
        return personen.stream()
                .filter(person -> teile(person)
                        .filter(teil -> personen.stream()
                                .filter(andere -> !andere.equals(person))
                                .flatMap(Haushalt::teile)
                                .noneMatch(teil::equals))
                        .anyMatch(teil -> woerter.stream().anyMatch(meint(teil))))
                .toList();
    }

    /** Wessen ganzer Name in der Zeile steht, zum Beispiel beide in „Jonas und Mira Beispiel“. */
    public List<Person> mitVollemNamen(String zeile) {
        List<String> woerter =
                WORTGRENZE.splitAsStream(zeile.toLowerCase(Locale.GERMAN)).toList();
        return personen.stream()
                .filter(person -> teile(person).findAny().isPresent()
                        && teile(person).allMatch(teil -> woerter.stream().anyMatch(meint(teil))))
                .toList();
    }

    /**
     * Ob sich der Text an mehrere zusammen richtet, etwa „Jonas und Mira Beispiel“ oder zwei Namen
     * untereinander im Anschriftenfeld. In ganzen Sätzen reicht es nicht, dass beide darin vorkommen.
     */
    boolean gemeinsamGenannt(String text) {
        List<String> zeilen = text.lines().filter(not(String::isBlank)).toList();
        return verbunden(text)
                || IntStream.range(0, zeilen.size())
                        .anyMatch(i -> nenntMehrere(zeilen.get(i))
                                || i > 0
                                        && nenntEinen(zeilen.get(i - 1))
                                        && nenntMehrere(zeilen.get(i - 1) + " " + zeilen.get(i)));
    }

    /** Zwei Namen mit „und“ dazwischen und höchstens Anrede und Nachname dabei, auch über das Ende der Zeile hinweg */
    private boolean verbunden(String text) {
        List<String> woerter = WORTGRENZE
                .splitAsStream(text.replace("&", " und "))
                .filter(not(String::isEmpty))
                .toList();
        return IntStream.range(0, woerter.size())
                .filter(i -> woerter.get(i).equalsIgnoreCase("und"))
                .anyMatch(i -> {
                    List<Person> davor = genannte(String.join(" ", woerter.subList(Math.max(0, i - UM_DAS_UND), i)));
                    List<Person> danach = genannte(
                            String.join(" ", woerter.subList(i + 1, Math.min(woerter.size(), i + 1 + UM_DAS_UND))));
                    return danach.stream().anyMatch(not(davor::contains)) && !davor.isEmpty();
                });
    }

    private boolean nenntMehrere(String zeile) {
        return WORTGRENZE.split(zeile.strip()).length <= WOERTER_ANSCHRIFT
                && genannte(zeile).size() > 1;
    }

    private boolean nenntEinen(String zeile) {
        return genannte(zeile).size() == 1;
    }

    private static Stream<String> teile(Person person) {
        return Arrays.stream(WORTGRENZE.split(person.name().toLowerCase(Locale.GERMAN)))
                .filter(teil -> teil.length() >= 3);
    }

    private static Predicate<String> meint(String teil) {
        return wort -> wort.equals(teil)
                || wort.equals(teil + "s")
                || teil.length() >= UNGENAU_AB && wort.length() == teil.length() && fehler(wort, teil) == 1;
    }

    private static int fehler(String wort, String teil) {
        int fehler = 0;
        for (int i = 0; i < wort.length(); i++) {
            if (wort.charAt(i) != teil.charAt(i)) {
                fehler++;
            }
        }
        return fehler;
    }
}
