package io.github.damaurer.wuehlmaus.sicherung;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.ChronoField;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;

/**
 * Welche Sicherungen bleiben: je Tag, Woche und Monat die neueste, und davon die letzten.
 *
 * <p>Gezählt werden nur Tage, Wochen und Monate, aus denen es eine gibt. War die Wühlmaus lange aus, bleiben die
 * alten Sicherungen deshalb stehen.
 */
final class Aufbewahrung {

    static final int TAGE = 7;
    static final int WOCHEN = 4;
    static final int MONATE = 12;

    private Aufbewahrung() {}

    static Set<Instant> behalte(Collection<Instant> vorhandene, ZoneId zeitzone) {
        List<Instant> neuesteZuerst =
                vorhandene.stream().sorted(Comparator.reverseOrder()).toList();
        Function<Instant, LocalDate> tag = zeit -> LocalDate.ofInstant(zeit, zeitzone);
        Set<Instant> bleiben = new TreeSet<>();
        bleiben.addAll(neuesteJe(neuesteZuerst, tag, TAGE));
        bleiben.addAll(neuesteJe(neuesteZuerst, tag.andThen(Aufbewahrung::montag), WOCHEN));
        bleiben.addAll(neuesteJe(neuesteZuerst, tag.andThen(YearMonth::from), MONATE));
        return bleiben;
    }

    private static LocalDate montag(LocalDate tag) {
        return tag.with(ChronoField.DAY_OF_WEEK, 1);
    }

    private static Collection<Instant> neuesteJe(List<Instant> neuesteZuerst, Function<Instant, ?> zeitraum, int zahl) {
        Map<Object, Instant> neueste = new LinkedHashMap<>();
        for (Instant zeit : neuesteZuerst) {
            neueste.putIfAbsent(zeitraum.apply(zeit), zeit);
        }
        return neueste.values().stream().limit(zahl).toList();
    }
}
