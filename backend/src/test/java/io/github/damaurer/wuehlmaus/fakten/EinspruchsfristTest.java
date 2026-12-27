package io.github.damaurer.wuehlmaus.fakten;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Die erwarteten Tage sind mit dem Kalender von Hand ausgezählt. */
class EinspruchsfristTest {

    @ParameterizedTest(name = "{0}: {1} in {2}")
    @CsvSource(nullValues = "-", textBlock = """
                    gewöhnlich,                               2025-08-14, -,       2025-08-18, 2025-09-18
                    Bekanntgabe am Samstag,                   2025-08-12, -,       2025-08-18, 2025-09-18
                    Bekanntgabe am Sonntag,                   2025-08-13, -,       2025-08-18, 2025-09-18
                    Ende am Samstag,                          2026-07-11, -,       2026-07-15, 2026-08-17
                    Ende am Sonntag,                          2026-06-08, -,       2026-06-12, 2026-07-13
                    Karfreitag bis Ostermontag,               2026-03-30, -,       2026-04-07, 2026-05-07
                    Weihnachten und das Wochenende danach,    2026-12-21, -,       2026-12-28, 2027-01-28
                    Bekanntgabe an Neujahr,                   2026-12-28, -,       2027-01-04, 2027-02-04
                    Ende an Neujahr,                          2026-11-27, -,       2026-12-01, 2027-01-04
                    Ende an Christi Himmelfahrt,              2027-04-02, -,       2027-04-06, 2027-05-07
                    kein 30. Februar und dann ein Samstag,    2026-01-26, -,       2026-01-30, 2026-03-02
                    31. Januar im Schaltjahr,                 2028-01-27, -,       2028-01-31, 2028-02-29
                    kein 31. April,                           2026-03-27, -,       2026-03-31, 2026-04-30
                    Ende an Allerheiligen,                    2027-09-27, NORDRHEIN_WESTFALEN, 2027-10-01, 2027-11-02
                    Allerheiligen anderswo,                   2027-09-27, BERLIN,  2027-10-01, 2027-11-01
                    Allerheiligen ohne Bundesland,            2027-09-27, -,       2027-10-01, 2027-11-01
                    Buß- und Bettag,                          2026-11-14, SACHSEN, 2026-11-19, 2026-12-21
                    Buß- und Bettag anderswo,                 2026-11-14, BAYERN,  2026-11-18, 2026-12-18
                    """)
    void rechnetEinenBriefAus(
            String fall, LocalDate bescheid, @Nullable Bundesland land, LocalDate bekanntgabe, LocalDate ende) {
        assertThat(Einspruchsfrist.nachBrief(bescheid, land)).isEqualTo(new Einspruchsfrist(bekanntgabe, ende));
    }

    @Test
    void elektronischVerschiebtSichNurDasEnde() {
        assertThat(Einspruchsfrist.nachDatenabruf(LocalDate.of(2025, 8, 12), null))
                .isEqualTo(new Einspruchsfrist(LocalDate.of(2025, 8, 16), LocalDate.of(2025, 9, 16)));
        assertThat(Einspruchsfrist.nachDatenabruf(LocalDate.of(2026, 11, 27), null)
                        .ende())
                .isEqualTo("2027-01-04");
    }

    /** Darauf verlässt sich, wer ohne Bundesland, bei zwei möglichen Tagen oder elektronisch vorsichtig rechnet. */
    @Test
    void werWenigerWeissBekommtNieEineSpaetereFrist() {
        for (LocalDate tag = Einspruchsfrist.AB; tag.getYear() < 2032; tag = tag.plusDays(1)) {
            LocalDate ohneLand = Einspruchsfrist.nachBrief(tag, null).ende();
            for (Bundesland land : Bundesland.values()) {
                LocalDate ende = Einspruchsfrist.nachBrief(tag, land).ende();
                assertThat(ohneLand).isBeforeOrEqualTo(ende);
                assertThat(Einspruchsfrist.nachDatenabruf(tag, land).ende()).isBeforeOrEqualTo(ende);
                assertThat(ende)
                        .isBeforeOrEqualTo(
                                Einspruchsfrist.nachBrief(tag.plusDays(1), land).ende());
                assertThat(Feiertage.werktagAb(ende, land)).isEqualTo(ende);
            }
        }
    }
}
