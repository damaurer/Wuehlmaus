package io.github.damaurer.wuehlmaus.fakten;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class WerteTest {

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "1.234,50 EUR | 1234.50",
                "1234,50 € | 1234.50",
                "€ 1.234,50 | 1234.50",
                "1 234,50 Euro | 1234.50",
                "2.804,00 | 2804.00",
                "75 EUR | 75.00",
                "75,- € | 75.00",
                "-691,00 EUR | -691.00",
                "691,00- | -691.00"
            })
    void betraege(String wert, String erwartet) {
        assertThat(Werte.betrag(wert)).contains(erwartet);
    }

    @ParameterizedTest
    @ValueSource(strings = {"1.234", "3.214 kWh", "2025", "004711", "19 %", "1,5", "EUR"})
    void keineBetraege(String wert) {
        assertThat(Werte.betrag(wert)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
        "13.02.2025, 2025-02-13",
        "1. November 2020, 2020-11-01",
        "07/2027, 2027-07",
        "April 2028, 2028-04",
        "März 2028, 2028-03"
    })
    void tageUndMonate(String wert, String erwartet) {
        assertThat(Werte.datum(wert)).contains(erwartet);
    }

    @ParameterizedTest
    @ValueSource(strings = {"13/2027", "2025", "2024/517", "01.01.2025 bis 31.12.2025", "Sommer 2025"})
    void keineTage(String wert) {
        assertThat(Werte.datum(wert)).isEmpty();
    }

    @Test
    void nummernOhneTrennzeichen() {
        assertThat(Werte.zeichen("KFZ-7733-1180-b")).isEqualTo("KFZ77331180B");
        assertThat(Werte.zeichen("–")).isEmpty();
    }
}
