package io.github.damaurer.wuehlmaus.fakten;

import static io.github.damaurer.wuehlmaus.fakten.Bundesland.*;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.Month;
import java.time.MonthDay;
import java.time.temporal.TemporalAdjusters;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Gesetzliche Feiertage nach den Feiertagsgesetzen der Länder, Stand Dezember 2026, abgeglichen mit
 * https://www.dgb.de/service/ratgeber/feiertage/.
 *
 * <p>Gilt ein Feiertag nur in einigen Gemeinden eines Landes, fehlt er hier: Fronleichnam in Sachsen und Thüringen,
 * Mariä Himmelfahrt in Bayern und das Friedensfest in Augsburg. Eine Frist endet dadurch höchstens zu früh, nie zu
 * spät.
 */
final class Feiertage {

    private static final Set<MonthDay> UEBERALL = Set.of(
            MonthDay.of(Month.JANUARY, 1),
            MonthDay.of(Month.MAY, 1),
            MonthDay.of(Month.OCTOBER, 3),
            MonthDay.of(Month.DECEMBER, 25),
            MonthDay.of(Month.DECEMBER, 26));

    private static final Map<MonthDay, Set<Bundesland>> JE_LAND = Map.of(
            // Heilige Drei Könige
            MonthDay.of(Month.JANUARY, 6),
            EnumSet.of(BADEN_WUERTTEMBERG, BAYERN, SACHSEN_ANHALT),
            // Internationaler Frauentag
            MonthDay.of(Month.MARCH, 8),
            EnumSet.of(BERLIN, MECKLENBURG_VORPOMMERN),
            // Mariä Himmelfahrt
            MonthDay.of(Month.AUGUST, 15),
            EnumSet.of(SAARLAND),
            // Weltkindertag
            MonthDay.of(Month.SEPTEMBER, 20),
            EnumSet.of(THUERINGEN),
            // Reformationstag
            MonthDay.of(Month.OCTOBER, 31),
            EnumSet.of(
                    BRANDENBURG,
                    BREMEN,
                    HAMBURG,
                    MECKLENBURG_VORPOMMERN,
                    NIEDERSACHSEN,
                    SACHSEN,
                    SACHSEN_ANHALT,
                    SCHLESWIG_HOLSTEIN,
                    THUERINGEN),
            // Allerheiligen
            MonthDay.of(Month.NOVEMBER, 1),
            EnumSet.of(BADEN_WUERTTEMBERG, BAYERN, NORDRHEIN_WESTFALEN, RHEINLAND_PFALZ, SAARLAND));

    private static final Set<Bundesland> FRONLEICHNAM =
            EnumSet.of(BADEN_WUERTTEMBERG, BAYERN, HESSEN, NORDRHEIN_WESTFALEN, RHEINLAND_PFALZ, SAARLAND);

    private Feiertage() {}

    /** @param land {@code null}, wenn es niemand gesagt hat. Dann zählen nur die Feiertage, die überall gelten */
    static LocalDate werktagAb(LocalDate tag, @Nullable Bundesland land) {
        LocalDate werktag = tag;
        while (werktag.getDayOfWeek() == DayOfWeek.SATURDAY
                || werktag.getDayOfWeek() == DayOfWeek.SUNDAY
                || istFeiertag(werktag, land)) {
            werktag = werktag.plusDays(1);
        }
        return werktag;
    }

    /** Ostersonntag und Pfingstsonntag fehlen, Sonntage zählen ohnehin nie als Werktage. */
    static boolean istFeiertag(LocalDate tag, @Nullable Bundesland land) {
        LocalDate ostern = ostersonntag(tag.getYear());
        return UEBERALL.contains(MonthDay.from(tag))
                || tag.equals(ostern.minusDays(2)) // Karfreitag
                || tag.equals(ostern.plusDays(1)) // Ostermontag
                || tag.equals(ostern.plusDays(39)) // Christi Himmelfahrt
                || tag.equals(ostern.plusDays(50)) // Pfingstmontag
                || land != null
                        && (JE_LAND.getOrDefault(MonthDay.from(tag), Set.of()).contains(land)
                                || FRONLEICHNAM.contains(land) && tag.equals(ostern.plusDays(60))
                                || land == SACHSEN && tag.equals(bussUndBettag(tag.getYear())));
    }

    /** Der Mittwoch vor dem 23. November. */
    private static LocalDate bussUndBettag(int jahr) {
        return LocalDate.of(jahr, Month.NOVEMBER, 23).with(TemporalAdjusters.previous(DayOfWeek.WEDNESDAY));
    }

    /** Nach der Osterformel von Gauß in der Fassung von Meeus, Jones und Butcher. */
    static LocalDate ostersonntag(int jahr) {
        int a = jahr % 19;
        int b = jahr / 100;
        int c = jahr % 100;
        int h = (19 * a + b - b / 4 - (b - (b + 8) / 25 + 1) / 3 + 15) % 30;
        int l = (32 + 2 * (b % 4) + 2 * (c / 4) - h - c % 4) % 7;
        int m = (a + 11 * h + 22 * l) / 451;
        int monatUndTag = h + l - 7 * m + 114;
        return LocalDate.of(jahr, monatUndTag / 31, monatUndTag % 31 + 1);
    }
}
