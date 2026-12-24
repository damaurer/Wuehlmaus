package io.github.damaurer.wuehlmaus.sicherung;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

class AufbewahrungTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    @Test
    void nachZweiJahrenBleibenTageWochenUndMonate() {
        LocalDate ende = LocalDate.of(2027, 6, 16); // ein Mittwoch
        Set<Instant> vorhandene = new TreeSet<>();
        for (LocalDate tag = ende.minusYears(2); !tag.isAfter(ende); tag = tag.plusDays(1)) {
            vorhandene.add(nachts(tag));
            // Jeden Tag aufgeräumt, wie im Betrieb. Was später gebraucht wird, darf dabei nicht verschwinden.
            vorhandene.retainAll(Aufbewahrung.behalte(vorhandene, BERLIN));
        }
        assertThat(vorhandene.stream()
                        .map(zeit -> LocalDate.ofInstant(zeit, BERLIN).toString()))
                .containsExactly(
                        "2026-07-31",
                        "2026-08-31",
                        "2026-09-30",
                        "2026-10-31",
                        "2026-11-30",
                        "2026-12-31",
                        "2027-01-31",
                        "2027-02-28",
                        "2027-03-31",
                        "2027-04-30",
                        "2027-05-30",
                        "2027-05-31",
                        "2027-06-06",
                        "2027-06-10",
                        "2027-06-11",
                        "2027-06-12",
                        "2027-06-13",
                        "2027-06-14",
                        "2027-06-15",
                        "2027-06-16");
    }

    @Test
    void amSelbenTagBleibtNurDieNeueste() {
        Instant morgens = Instant.parse("2027-06-16T04:00:00Z");
        Instant abends = Instant.parse("2027-06-16T20:00:00Z");
        assertThat(Aufbewahrung.behalte(List.of(abends, morgens), BERLIN)).containsExactly(abends);
    }

    @Test
    void nachEinerLangenPauseBleibenDieAlten() {
        Instant frueher = nachts(LocalDate.of(2024, 1, 1));
        Instant heute = nachts(LocalDate.of(2027, 6, 16));
        assertThat(Aufbewahrung.behalte(List.of(frueher, heute), BERLIN)).containsExactly(frueher, heute);
        assertThat(Aufbewahrung.behalte(List.of(), BERLIN)).isEmpty();
    }

    private static Instant nachts(LocalDate tag) {
        return tag.atTime(3, 30).atZone(BERLIN).toInstant();
    }
}
