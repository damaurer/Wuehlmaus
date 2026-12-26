package io.github.damaurer.wuehlmaus.erwartungen;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class ZeitreiheTest {

    private static final LocalDate HEUTE = LocalDate.of(2026, 12, 20);

    @Test
    void meldetGenauDenFehlendenKontoauszug() {
        // Ausgestellt am letzten Werktag oder kurz danach, wie bei einer echten Bank
        List<LocalDate> tage = tage(
                "2026-01-30",
                "2026-02-27",
                "2026-03-31",
                "2026-04-30",
                "2026-06-01",
                "2026-06-30",
                "2026-07-31",
                "2026-08-31",
                "2026-09-30",
                "2026-11-02",
                "2026-11-30");
        assertThat(Zeitreihe.erkenne(tage, HEUTE)).contains(Rhythmus.MONAT);
        assertThat(fehlt(tage, Rhythmus.MONAT)).isEmpty();
        for (int i = 1; i < tage.size() - 1; i++) {
            LocalDate weg = tage.get(i);
            List<LocalDate> rest = tage.stream().filter(tag -> !tag.equals(weg)).toList();
            assertThat(Zeitreihe.erkenne(rest, HEUTE)).as("ohne " + weg).contains(Rhythmus.MONAT);
            assertThat(fehlt(rest, Rhythmus.MONAT))
                    .as("ohne " + weg)
                    .singleElement()
                    .satisfies(tag -> assertThat(tag).isBetween(weg.minusDays(5), weg.plusDays(5)));
        }
        List<LocalDate> ohneNovember = tage.subList(0, tage.size() - 1);
        assertThat(fehlt(ohneNovember, Rhythmus.MONAT)).containsExactly(LocalDate.of(2026, 12, 2));
    }

    @Test
    void dasNaechsteFehltErstNachEinerFrist() {
        List<LocalDate> tage = tage("2026-07-31", "2026-08-31", "2026-09-30", "2026-10-31");
        LocalDate erwartet = LocalDate.of(2026, 11, 30);
        assertThat(Zeitreihe.luecken(tage, Rhythmus.MONAT, erwartet.plusDays(13)))
                .isEqualTo(new Zeitreihe.Luecken(List.of(), erwartet));
        assertThat(Zeitreihe.luecken(tage, Rhythmus.MONAT, erwartet.plusDays(14)))
                .isEqualTo(new Zeitreihe.Luecken(List.of(erwartet), LocalDate.of(2026, 12, 31)));
    }

    @Test
    void erkenntVierteljahrHalbjahrUndJahr() {
        assertThat(Zeitreihe.erkenne(tage("2026-03-31", "2026-07-02", "2026-09-30"), HEUTE))
                .contains(Rhythmus.QUARTAL);
        assertThat(Zeitreihe.erkenne(tage("2025-08-10", "2026-02-15", "2026-08-05"), HEUTE))
                .contains(Rhythmus.HALBJAHR);
        List<LocalDate> jahre = tage("2021-03-15", "2022-04-20", "2024-03-01", "2025-05-02", "2026-04-01");
        assertThat(Zeitreihe.erkenne(jahre, HEUTE)).contains(Rhythmus.JAHR);
        assertThat(fehlt(jahre, Rhythmus.JAHR))
                .singleElement()
                .satisfies(tag -> assertThat(tag.getYear()).isEqualTo(2023));
    }

    @Test
    void eineKorrekturDazwischenVerschiebtNichts() {
        List<LocalDate> tage =
                tage("2026-07-01", "2026-08-01", "2026-08-18", "2026-09-01", "2026-11-01", "2026-12-01", "2026-12-03");
        assertThat(Zeitreihe.erkenne(tage, HEUTE)).contains(Rhythmus.MONAT);
        assertThat(fehlt(tage, Rhythmus.MONAT)).containsExactly(LocalDate.of(2026, 10, 2));
    }

    @Test
    void stelltDerAbsenderDenTagUmFehltNichts() {
        List<LocalDate> tage = tage(
                "2026-05-01",
                "2026-06-01",
                "2026-07-01",
                "2026-08-01",
                "2026-08-16",
                "2026-09-16",
                "2026-10-16",
                "2026-11-16",
                "2026-12-16");
        assertThat(fehlt(tage, Rhythmus.MONAT)).isEmpty();
        assertThat(Zeitreihe.erkenne(tage, HEUTE)).contains(Rhythmus.MONAT);
    }

    @Test
    void ohneRegelOderSeitLangemVorbeiIstNichtsZuErwarten() {
        assertThat(Zeitreihe.erkenne(tage("2026-10-01", "2026-11-01", "2026-12-01"), HEUTE))
                .isEmpty();
        assertThat(Zeitreihe.erkenne(tage("2025-01-01", "2025-02-01", "2025-03-01", "2025-04-01"), HEUTE))
                .isEmpty();
        assertThat(Zeitreihe.erkenne(tage("2026-01-05", "2026-01-20", "2026-05-03", "2026-10-28", "2026-12-01"), HEUTE))
                .isEmpty();
        // Jede Woche etwas ist zu oft, auch wenn sich darin immer eines im Monatsabstand findet.
        List<LocalDate> woechentlich = IntStream.range(0, 40)
                .mapToObj(woche -> HEUTE.minusWeeks(woche))
                .toList();
        assertThat(Zeitreihe.erkenne(woechentlich, HEUTE)).isEmpty();
    }

    /** Zufällige Einkäufe dürfen gelegentlich regelmäßig aussehen, aber nicht oft. Der Zufall ist hier immer derselbe. */
    @Test
    void zufaelligeRechnungenGeltenSeltenAlsRegelmaessig() {
        Random zufall = new Random(79);
        int erkannt = 0;
        for (int versuch = 0; versuch < 1000; versuch++) {
            int anzahl = 3 + zufall.nextInt(20);
            List<LocalDate> tage = new ArrayList<>();
            for (int i = 0; i < anzahl; i++) {
                tage.add(HEUTE.minusDays(zufall.nextInt(730)));
            }
            erkannt += Zeitreihe.erkenne(tage, HEUTE).isPresent() ? 1 : 0;
        }
        assertThat(erkannt).isLessThan(50);
    }

    private static List<LocalDate> fehlt(List<LocalDate> tage, Rhythmus rhythmus) {
        return Zeitreihe.luecken(tage, rhythmus, HEUTE).fehlt();
    }

    private static List<LocalDate> tage(String... tage) {
        return Stream.of(tage).map(LocalDate::parse).toList();
    }
}
