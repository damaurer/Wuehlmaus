package io.github.damaurer.wuehlmaus.einordnung;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class DatumsangabenTest {

    @ParameterizedTest
    @ValueSource(
            strings = {
                "03.11.2025",
                "3. 11. 2025",
                "3.11.25",
                "03/11/2025",
                "2025-11-03",
                "Musterstadt, 3. November 2025",
                "3. Nov. 2025",
                "3.NOVEMBER 2025"
            })
    void jedeSchreibweiseZaehlt(String text) {
        assertThat(Datumsangaben.in("Vom " + text + " an")).containsExactly(LocalDate.of(2025, 11, 3));
    }

    @Test
    void auchDerMaerz() {
        assertThat(Datumsangaben.in("1. März 2024, 2. Maerz 2024, 3. Mrz 2024"))
                .containsExactlyInAnyOrder(
                        LocalDate.of(2024, 3, 1), LocalDate.of(2024, 3, 2), LocalDate.of(2024, 3, 3));
    }

    @ParameterizedTest
    @ValueSource(strings = {"31.02.2025", "Telefon 030/12/99999", "2025", "November 2025", "Nr. 12345.11.20251"})
    void anderesIstKeinDatum(String text) {
        assertThat(Datumsangaben.in(text)).isEmpty();
    }
}
