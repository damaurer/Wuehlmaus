package io.github.damaurer.wuehlmaus.fakten;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class FeiertageTest {

    @ParameterizedTest
    @ValueSource(
            strings = {
                "2024-03-31",
                "2025-04-20",
                "2026-04-05",
                "2027-03-28",
                "2028-04-16",
                "2029-04-01",
                "2038-04-25",
                "2285-03-22"
            })
    void kenntOstern(LocalDate ostern) {
        assertThat(Feiertage.ostersonntag(ostern.getYear())).isEqualTo(ostern);
    }

    /** Karfreitag bis zweiter Weihnachtstag 2027, wie sie der DGB nennt. */
    @Test
    void neunGeltenUeberall() {
        assertThat(feiertage(2027, null))
                .containsExactly(
                        "2027-01-01",
                        "2027-03-26",
                        "2027-03-29",
                        "2027-05-01",
                        "2027-05-06",
                        "2027-05-17",
                        "2027-10-03",
                        "2027-12-25",
                        "2027-12-26");
    }

    @ParameterizedTest
    @CsvSource(textBlock = """
                    BADEN_WUERTTEMBERG,     2027-01-06 2027-05-27 2027-11-01
                    BAYERN,                 2027-01-06 2027-05-27 2027-11-01
                    BERLIN,                 2027-03-08
                    BRANDENBURG,            2027-10-31
                    BREMEN,                 2027-10-31
                    HAMBURG,                2027-10-31
                    HESSEN,                 2027-05-27
                    MECKLENBURG_VORPOMMERN, 2027-03-08 2027-10-31
                    NIEDERSACHSEN,          2027-10-31
                    NORDRHEIN_WESTFALEN,    2027-05-27 2027-11-01
                    RHEINLAND_PFALZ,        2027-05-27 2027-11-01
                    SAARLAND,               2027-05-27 2027-08-15 2027-11-01
                    SACHSEN,                2027-10-31 2027-11-17
                    SACHSEN_ANHALT,         2027-01-06 2027-10-31
                    SCHLESWIG_HOLSTEIN,     2027-10-31
                    THUERINGEN,             2027-09-20 2027-10-31
                    """)
    void dazuKommenDieDesLandes(Bundesland land, String zusaetzliche) {
        var ueberall = Arrays.asList(feiertage(2027, null));
        assertThat(Stream.of(feiertage(2027, land)).filter(tag -> !ueberall.contains(tag)))
                .containsExactly(zusaetzliche.split(" "));
    }

    @Test
    void derBussUndBettagWandert() {
        assertThat(feiertage(2026, Bundesland.SACHSEN)).contains("2026-11-18");
        assertThat(feiertage(2028, Bundesland.SACHSEN)).contains("2028-11-22");
        assertThat(feiertage(2033, Bundesland.SACHSEN)).contains("2033-11-16");
    }

    private static String[] feiertage(int jahr, Bundesland land) {
        return LocalDate.of(jahr, 1, 1)
                .datesUntil(LocalDate.of(jahr + 1, 1, 1))
                .filter(tag -> Feiertage.istFeiertag(tag, land))
                .map(LocalDate::toString)
                .toArray(String[]::new);
    }
}
