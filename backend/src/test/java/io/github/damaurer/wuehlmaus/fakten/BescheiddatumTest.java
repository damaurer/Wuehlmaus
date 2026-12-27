package io.github.damaurer.wuehlmaus.fakten;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.testsatz.Testdokument;
import io.github.damaurer.wuehlmaus.testsatz.Testsatz;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class BescheiddatumTest {

    private static final String BELEHRUNG = """

            Gegen diesen Bescheid können Sie Einspruch einlegen. Er ist beim Finanzamt Musterhausen einzureichen.
            Die Frist für die Einlegung des Einspruchs beträgt
            einen Monat.
            """;

    @Test
    void findetImTestsatzGenauDieSteuerbescheide() {
        for (Testdokument dokument : Testsatz.dokumente()) {
            List<Seite> seiten = new ArrayList<>();
            dokument.seiten().forEach(text -> seiten.add(new Seite(seiten.size() + 1, text)));
            boolean steuerbescheid = dokument.name().matches("steuerbescheid-.*|kfz-steuer|kindergeld-2025");
            assertThat(Bescheiddatum.in(seiten))
                    .as(dokument.name())
                    .extracting(Fakt::vergleichswert)
                    .isEqualTo(steuerbescheid ? List.of(dokument.datum().toString()) : List.of());
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    Datum: 05.06.2026                                              | 2026-06-05
                    Datum des Bescheids 5. Juni 2026                               | 2026-06-05
                    Steuernummer 12/345/67890  Musterhausen, den 05.06.2026        | 2026-06-05
                    Bescheid für 2025 über Einkommensteuer vom 05.06.2026          | 2026-06-05
                    05.06.2026                                                     | 2026-06-05
                    Datum: 05.06.2026~Geburtsdatum: 01.02.1980                     | 2026-06-05
                    Datum: 05.06.2026~Dieser Bescheid ändert den Bescheid vom 03.02.2026 | 2026-06-05
                    Datum: 05.06.2026~05.05.2026                                   | 2026-06-05
                    Datum: 05.06.2026~Musterhausen, 03.06.2026                     | 2026-06-05 2026-06-03
                    05.06.2026~17.06.1988                                          | 2026-06-05
                    """)
    void nimmtDieSichersteStelle(String kopf, String erwartet) {
        String text = "Finanzamt Musterhausen\n" + kopf.replace('~', '\n') + "\nSteuerbescheid\n" + BELEHRUNG;
        List<Fakt> gefunden = Bescheiddatum.in(List.of(new Seite(1, text)));
        assertThat(gefunden).extracting(Fakt::vergleichswert).containsExactly(erwartet.split(" "));
        assertThat(gefunden)
                .allSatisfy(fakt ->
                        assertThat(text.substring(fakt.anfang(), fakt.ende())).isEqualTo(fakt.wert()));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                // Ohne Belehrung läuft ein Jahr statt eines Monats.
                "Finanzamt Musterhausen\nDatum: 05.06.2026\nSteuerbescheid",
                "Finanzamt Musterhausen\nDatum: 05.06.2026\nBußgeldbescheid\nEinspruch binnen zwei Wochen, nach einem Monat",
                "Finanzamt Musterhausen\nDatum: 05.06.2026\nEinspruchsentscheidung zum Steuerbescheid\nEinspruch, einen Monat",
                "Stadt Musterhausen\nDatum: 05.06.2026\nGebührenbescheid\nInnerhalb eines Monats Widerspruch",
                "Finanzamt Musterhausen\nBescheid ohne Tag\nEinspruch innerhalb von einem Monat, also einen Monat lang"
            })
    void sagtLieberNichts(String text) {
        assertThat(Bescheiddatum.in(List.of(new Seite(1, text)))).isEmpty();
    }
}
