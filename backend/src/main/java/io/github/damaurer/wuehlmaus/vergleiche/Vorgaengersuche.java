package io.github.damaurer.wuehlmaus.vergleiche;

import static java.util.stream.Collectors.groupingBy;

import io.github.damaurer.wuehlmaus.vergleiche.Abrechnungskopf.Zeitraum;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/** Welche Abrechnung die vorige war. Im Zweifel keine: Ein falscher Vergleich ist schlimmer als keiner. */
final class Vorgaengersuche {

    /**
     * @param absender ohne Rechtsform, siehe {@code Absendernamen}
     * @param besitz wem sie gehört, leer, solange das nicht feststeht
     * @param tag Datum des Dokuments
     */
    record Abrechnung(
            UUID id,
            long nummer,
            String absender,
            String besitz,
            String titel,
            @Nullable LocalDate tag,
            Abrechnungskopf kopf) {

        Zeitraum zeitraum() {
            return kopf.zeitraum();
        }
    }

    record Paar(Abrechnung neue, Abrechnung vorige) {}

    /** Kürzere kommen mehrmals im Jahr. Dort fällt eine Erhöhung bei den Verträgen auf. */
    private static final int TAGE_MINDESTENS = 80;

    private static final int FAST_EIN_JAHR = 300;

    /** Fehlt mehr als ein Jahr dazwischen, ist es kein Vergleich mit dem Vorjahr mehr. */
    private static final int LUECKE_HOECHSTENS = 370;

    private static final int UEBERSCHNEIDUNG = 15;

    /** So weit weichen gleich lange Zeiträume höchstens ab, zum Beispiel wegen des Schaltjahrs. */
    private static final int GLEICH_LANG = 10;

    private static final Pattern KORREKTUR = Pattern.compile(
            "korrektur|korrigiert|berichtig|geändert|änderung", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private Vorgaengersuche() {}

    static boolean verschiedenLang(Zeitraum einer, Zeitraum anderer) {
        return Math.abs(einer.tage() - anderer.tage()) > GLEICH_LANG;
    }

    /** Je Reihe nur das neueste Paar. */
    static List<Paar> neueste(Collection<Abrechnung> alle) {
        List<Paar> ergebnis = new ArrayList<>();
        Map<String, List<Abrechnung>> jeAbsender =
                alle.stream().collect(groupingBy(Abrechnung::absender, LinkedHashMap::new, Collectors.toList()));
        for (List<Abrechnung> gruppe : jeAbsender.values()) {
            for (Abrechnung eine : gruppe) {
                boolean ueberholt = gruppe.stream()
                        .anyMatch(andere -> passen(eine, andere)
                                && (istVorher(eine, andere) || gleicheZeit(eine, andere) && ersetzt(andere, eine)));
                if (!ueberholt) {
                    vorige(eine, gruppe).ifPresent(vorige -> ergebnis.add(new Paar(eine, vorige)));
                }
            }
        }
        return ergebnis;
    }

    /** @param alle auch andere Absender */
    static Optional<Abrechnung> vorige(Abrechnung neue, Collection<Abrechnung> alle) {
        List<Abrechnung> moegliche = alle.stream()
                .filter(andere -> andere.absender().equals(neue.absender()))
                .filter(andere -> passen(neue, andere) && istVorher(andere, neue))
                .filter(andere -> abstand(andere, neue) <= LUECKE_HOECHSTENS)
                .filter(andere -> vergleichbar(neue.zeitraum(), andere.zeitraum()))
                .toList();
        boolean genau = moegliche.stream().anyMatch(andere -> gleicheSache(neue, andere));
        List<Abrechnung> beste = moegliche.stream()
                .filter(andere -> !genau || gleicheSache(neue, andere))
                .sorted(Comparator.comparing(
                        (Abrechnung andere) -> andere.zeitraum().bis(), Comparator.reverseOrder()))
                .toList();
        if (beste.isEmpty()) {
            return Optional.empty();
        }
        List<Abrechnung> gleichzeitige = beste.stream()
                .filter(andere -> gleicheZeit(andere, beste.getFirst()))
                .sorted((eine, andere) -> ersetzt(eine, andere) ? -1 : 1)
                .toList();
        // Zwei für dieselbe Zeit: Entweder berichtigt eine die andere, oder es geht um zwei Wohnungen.
        Abrechnung letzte = gleichzeitige.getFirst();
        return gleichzeitige.size() == 1 || gleichzeitige.stream().anyMatch(Vorgaengersuche::istKorrektur)
                ? Optional.of(letzte)
                : gleichzeitige.stream().allMatch(eine -> gleicheKennung(eine, letzte))
                        ? Optional.of(letzte)
                        : Optional.empty();
    }

    private static boolean passen(Abrechnung eine, Abrechnung andere) {
        return !eine.id().equals(andere.id())
                && (eine.besitz().equals(andere.besitz())
                        || eine.besitz().isEmpty()
                        || andere.besitz().isEmpty())
                && eine.kopf().passtZu(andere.kopf());
    }

    private static boolean gleicheSache(Abrechnung eine, Abrechnung andere) {
        return eine.kopf().sache().equals(andere.kopf().sache());
    }

    /** Steht auf beiden dieselbe Nummer des Vertrags, geht es um dasselbe. Eine Kundennummer genügt nicht. */
    private static boolean gleicheKennung(Abrechnung eine, Abrechnung andere) {
        return eine.id().equals(andere.id())
                || eine.kopf().kennungen().entrySet().stream()
                        .anyMatch(kennung -> !kennung.getKey().equals("kunden")
                                && kennung.getValue()
                                        .equals(andere.kopf().kennungen().get(kennung.getKey())));
    }

    private static boolean istVorher(Abrechnung frueher, Abrechnung spaeter) {
        return frueher.zeitraum().von().isBefore(spaeter.zeitraum().von())
                && frueher.zeitraum().bis().isBefore(spaeter.zeitraum().von().plusDays(UEBERSCHNEIDUNG));
    }

    private static long abstand(Abrechnung frueher, Abrechnung spaeter) {
        return ChronoUnit.DAYS.between(
                frueher.zeitraum().bis(), spaeter.zeitraum().von());
    }

    private static boolean gleicheZeit(Abrechnung eine, Abrechnung andere) {
        return !istVorher(eine, andere) && !istVorher(andere, eine);
    }

    private static boolean ersetzt(Abrechnung neuer, Abrechnung aelter) {
        LocalDate tag = neuer.tag();
        LocalDate dort = aelter.tag();
        return tag == null || dort == null || tag.equals(dort) ? neuer.nummer() > aelter.nummer() : tag.isAfter(dort);
    }

    private static boolean istKorrektur(Abrechnung eine) {
        return KORREKTUR.matcher(eine.titel()).find();
    }

    private static boolean vergleichbar(Zeitraum neu, Zeitraum alt) {
        if (neu.tage() < TAGE_MINDESTENS || alt.tage() < TAGE_MINDESTENS) {
            return false;
        }
        // Kommt sie jedes Quartal, zählt dasselbe Quartal im Jahr davor.
        return neu.tage() >= FAST_EIN_JAHR
                || alt.tage() >= FAST_EIN_JAHR
                || Math.abs(ChronoUnit.DAYS.between(alt.von(), neu.von()) - 365) <= 20;
    }
}
