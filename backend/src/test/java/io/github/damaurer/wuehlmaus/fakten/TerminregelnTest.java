package io.github.damaurer.wuehlmaus.fakten;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalTime;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class TerminregelnTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    ', um 19:30 Uhr im Raum 104 statt'                | 19:30
                    ', ab 15:00 Uhr im Innenhof'                      | 15:00
                    ' zwischen 8:00 und 11:30 Uhr'                    | 08:00
                    ' (Donnerstag), 9 Uhr'                            | 09:00
                    ', 14.15 Uhr'                                     | 14:15
                    '\nUhrzeit: 10:30'                                | 10:30
                    ' von 8 bis 12 Uhr'                               | 08:00
                    ' 8–18 Uhr'                                       | 08:00
                    ', liest die Firma zwischen 8:00 und 11:30 Uhr'   |
                    ' 10.50 €'                                        |
                    ' 2 Personen, 10 Uhr'                             |
                    ' 25:10 Uhr'                                      |
                    ' 12.01.2026'                                     |
                    ''                                                |
                    """)
    void liestDieUhrzeitNurGleichDahinter(String danach, @Nullable LocalTime erwartet) {
        assertThat(Terminregeln.uhrzeit(danach.replace("\\n", "\n")).orElse(null))
                .isEqualTo(erwartet);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    Termin                     | ''              | true
                    Ablesung der Heizkörper    | ''              | true
                    Elternabend                | ''              | true
                    Hoffest                    | ''              | true
                    Einschulung                | ' um 10:00 Uhr' | true
                                               | ' um 10:00 Uhr' | true
                    Buchungstermin             | ''              | true
                    Klassenliste               | ''              | false
                                               | ''              | false
                    Rechnungsdatum             | ' 10:15 Uhr'    | false
                    Zahlungstermin             | ''              | false
                    Kündigungstermin           | ''              | false
                    Vertragsbeginn             | ''              | false
                    Abbuchung am               | ''              | false
                    Geburtsdatum               | ''              | false
                    Garantie bis               | ''              | false
                    Festnetz ab                | ''              | false
                    """)
    void erkenntTermineAmNamenOderAnDerUhrzeit(@Nullable String bezeichnung, String danach, boolean erwartet) {
        assertThat(Terminregeln.istTermin(bezeichnung, danach)).isEqualTo(erwartet);
    }
}
