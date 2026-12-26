package io.github.damaurer.wuehlmaus.kontobewegungen;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Alles andere prüft {@link KontobewegungenTest} an ganzen Rechnungen. */
class ZahlungsprueferTest {

    @ParameterizedTest
    @CsvSource(textBlock = """
            Rechnung 4711 vom 3.11.,      4711,         true
            RE-NR 47 11/2026,             47-11/2026,   true
            re-2026-0815 Danke,           RE-2026-0815, true
            re 2026 0815,                 RE-2026-0815, true
            Kunde 99 Rechnung RE20260815, RE-2026-0815, true
            Rechnung 47110,               4711,         false
            Rechnung 14711,               4711,         false
            Rechnung 2026-11,             2026-1,       false
            Rechnung 2026-1-2,            2026-1,       false
            Rechnung 3-20261,             20261,        false
            Rechnung 12,                  12,           false
            Rechnung ABCDE,               ABCDE,        false
            Miete,                        4711,         false
            '',                           4711,         false
            """)
    void eineNummerMussGanzDastehen(String zweck, String nummer, boolean genannt) {
        assertThat(Zahlungspruefer.nennt(zweck, nummer)).isEqualTo(genannt);
    }
}
