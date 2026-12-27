package io.github.damaurer.wuehlmaus.vergleiche;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.fakten.Vertragsangabe.Takt;
import io.github.damaurer.wuehlmaus.kontobewegungen.Kontobewegungen.Zahlungsausgang;
import io.github.damaurer.wuehlmaus.vergleiche.Preisreihe.Sprung;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class PreisreiheTest {

    @Test
    void merktWennEineAbbuchungHoeherWird() {
        List<Zahlungsausgang> monatlich = zahlungen(
                "2026-01-02 39.95",
                "2026-02-02 39.95",
                "2026-03-02 39.95",
                // Eine Nachzahlung dazwischen stört nicht.
                "2026-03-15 91.28",
                "2026-04-01 44.95",
                "2026-05-04 44.95");
        assertThat(Preisreihe.finde(monatlich)).hasValueSatisfying(sprung -> {
            assertThat(sprung.takt()).isEqualTo(Takt.MONAT);
            assertThat(sprung.letzte().tag()).isEqualTo("2026-03-02");
            assertThat(sprung.erste().tag()).isEqualTo("2026-04-01");
            assertThat(sprung.beleg().tag()).isEqualTo("2026-05-04");
        });
        assertThat(Preisreihe.finde(zahlungen("2025-01-02 431.72", "2026-01-02 455.10")))
                .map(Sprung::takt)
                .hasValue(Takt.JAHR);
        assertThat(Preisreihe.finde(zahlungen("2025-10-01 55.08", "2026-01-02 55.08", "2026-04-01 58.00")))
                .map(Sprung::takt)
                .hasValue(Takt.QUARTAL);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                // Erst einmal höher
                "2026-01-02 39.95,2026-02-02 39.95,2026-03-02 44.95",
                // Billiger
                "2026-01-02 44.95,2026-02-02 44.95,2026-03-02 39.95,2026-04-02 39.95",
                // Unregelmäßig
                "2026-01-02 20.00,2026-01-20 20.00,2026-03-02 35.00,2026-03-09 35.00",
                "2026-01-02 39.95"
            })
    void schweigtSonst(String zahlungen) {
        assertThat(Preisreihe.finde(zahlungen(zahlungen.split(",")))).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    Der Preis steigt von bisher 39,95 € auf 44,95 € im Monat. | 39.95 | 44.95
                    Wir bitten Sie, der Erhöhung Ihrer Grundmiete von 890,00 EUR auf 1.035,00 EUR ab dem 01.01.2025 zuzustimmen. | 890.00 | 1035.00
                    Ab Mai zahlen Sie 12,99 Euro statt 9,99 Euro. | 9.99 | 12.99
                    """)
    void liestBeidePreiseAusEinemSatz(String text, BigDecimal alt, BigDecimal neu) {
        assertThat(Preissatz.finde(text)).hasValueSatisfying(preis -> {
            assertThat(preis.alt()).isEqualTo(alt);
            assertThat(preis.neu()).isEqualTo(neu);
            assertThat(text.substring(preis.anfangNeu(), preis.endeNeu())).matches("[\\d.,]+");
        });
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Wir erhöhen Ihr Grundgehalt von 4.350,00 EUR auf 4.480,00 EUR brutto.",
                "Der Preis sinkt von 44,95 € auf 39,95 €.",
                "Unser Zusatzbeitrag steigt von 1,7 auf 2,4 Prozent.",
                "Die Selbstbeteiligung steigt von 150 € auf 300 €."
            })
    void andereSaetzeMeintErNicht(String text) {
        assertThat(Preissatz.finde(text)).isEmpty();
    }

    private static List<Zahlungsausgang> zahlungen(String... zeilen) {
        return Stream.of(zeilen)
                .map(zeile -> zeile.split(" "))
                .map(teile -> new Zahlungsausgang(
                        LocalDate.parse(teile[0]), new BigDecimal(teile[1]), "Muster", "", 1, Instant.EPOCH))
                .toList();
    }
}
