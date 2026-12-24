package io.github.damaurer.wuehlmaus.fakten;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PruefziffernTest {

    /** Beispiele aus dem Verzeichnis der IBAN-Formate */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "DE89370400440532013000",
                "AT611904300234573201",
                "CH9300762011623852957",
                "GB29NWBK60161331926819",
                "FR1420041010050500013M02606"
            })
    void richtigeIban(String iban) {
        assertThat(Pruefziffern.iban(iban)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "DE89370400440532013001", // eine Ziffer anders
                "DE89370400440532010300", // zwei vertauscht
                "DE8937040044053201300", // zu kurz
                "XX89370400440532013000",
                "DE",
                ""
            })
    void falscheIban(String iban) {
        assertThat(Pruefziffern.iban(iban)).isFalse();
    }

    @Test
    void jedeEinzelneVerwechslungFaelltAuf() {
        String iban = "DE89370400440532013000";
        for (int stelle = 2; stelle < iban.length(); stelle++) {
            for (char ziffer = '0'; ziffer <= '9'; ziffer++) {
                String falsch = iban.substring(0, stelle) + ziffer + iban.substring(stelle + 1);
                assertThat(Pruefziffern.iban(falsch)).as(falsch).isEqualTo(falsch.equals(iban));
            }
        }
    }

    @Test
    void steuerId() {
        assertThat(Pruefziffern.steuerId("04271635847")).isTrue();
        assertThat(Pruefziffern.steuerId("86095742719")).isTrue();
        assertThat(Pruefziffern.steuerId("86095742718")).isFalse();
        assertThat(Pruefziffern.steuerId("0427163584")).isFalse();
        assertThat(Pruefziffern.steuerId("01234567890"))
                .as("Eine Ziffer muss mehrfach vorkommen")
                .isFalse();
        assertThat(Pruefziffern.steuerId("11111111111")).isFalse();
    }
}
