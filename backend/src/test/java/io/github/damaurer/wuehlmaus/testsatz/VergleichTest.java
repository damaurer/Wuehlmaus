package io.github.damaurer.wuehlmaus.testsatz;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class VergleichTest {

    @ParameterizedTest
    @CsvSource(
            delimiter = ';',
            value = {
                "Bis zum 24. Oktober 2025.; 24.10.2025",
                "Am 2025-10-24; 24.10.2025",
                "Bis zum 24.10.25.; 24.10.2025",
                "Am 1.7.2025 geht es los; 01.07.2025",
                "Im Juli 2027; 07/2027",
                "Es sind 1149 €.; 1.149,00 EUR",
                "Es sind 1.149,00 Euro; 1.149,00 EUR",
                "Es sind 68,00 EUR; 68 EUR",
                "3214 kWh; 3.214 kWh",
                "Du hast 30 Tage; 30",
                "Sie lautet DE38009900014711001234.; DE38 0099 0001 4711 0012 34",
                "Nummer 198 / 215 / 08154; 198/215/08154",
                "3 Jahre; drei Jahre | 3 Jahre"
            })
    void erkenntGleicheAngaben(String text, String erwartet) {
        assertThat(Vergleich.enthaelt(text, erwartet)).isTrue();
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = ';',
            value = {
                "Bis zum 25. Oktober 2025; 24.10.2025",
                "Es sind 11.149,00 EUR; 1.149,00 EUR",
                "Es sind 1.149,50 EUR; 1.149,00 EUR",
                "Du hast 130 Tage; 30",
                "Es war 2030; 30",
                "DE38 0099 0001 4711 0012 35; DE38 0099 0001 4711 0012 34",
                "''; 30"
            })
    void erkenntAbweichungen(String text, String erwartet) {
        assertThat(Vergleich.enthaelt(text, erwartet)).isFalse();
    }

    @Test
    void findetNummernOhneBeleg() {
        String belege = "Am 24.10.2025 fließen 1.149,00 EUR auf DE38 0099 0001 4711 0012 34, Zeichen KF-6B-2026";

        assertThat(Vergleich.unbelegt("Am 24. Oktober 2025 sind es 1149 € auf DE38009900014711001234.", belege))
                .isEmpty();
        assertThat(Vergleich.unbelegt("1. Zeichen KF-6B-2026, 2. nichts", belege))
                .isEmpty();
        assertThat(Vergleich.unbelegt("Am 25.10.2025 sind es 1.194,00 EUR", belege))
                .containsExactly("1.194,00", "2025-10-25");
        assertThat(Vergleich.unbelegt("DE38 0099 4711 0001 0012 34", belege)).hasSize(1);
        assertThat(Vergleich.unbelegt("Nummer 471", belege)).containsExactly("471");
    }
}
