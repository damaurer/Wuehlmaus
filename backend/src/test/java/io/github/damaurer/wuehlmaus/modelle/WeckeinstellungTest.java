package io.github.damaurer.wuehlmaus.modelle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.modelle.Weckeinstellungen.Weckangaben;
import java.time.LocalTime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class WeckeinstellungTest {

    private static final String MAC = "3c:7c:3f:12:a4:9e";

    @ParameterizedTest
    @ValueSource(
            strings = {
                "3C:7C:3F:12:A4:9E",
                "3c-7c-3f-12-a4-9e",
                "3c7c.3f12.a49e",
                "3C7C3F12A49E",
                "  3c:7c:3f:12:a4:9e "
            })
    void nimmtJedeUeblicheSchreibweise(String eingabe) {
        assertThat(Weckeinstellungen.pruefe(nurFragen(eingabe)).mac()).isEqualTo(MAC);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "3c:7c:3f:12:a4",
                "3c:7c:3f:12:a4:9g",
                "192.168.178.20",
                "00:00:00:00:00:00",
                "ff:ff:ff:ff:ff:ff",
                "01:00:5e:00:00:01"
            })
    void lehntAbWasKeineNetzwerkkarteIst(String eingabe) {
        assertThatExceptionOfType(Abgelehnt.class).isThrownBy(() -> Weckeinstellungen.pruefe(nurFragen(eingabe)));
    }

    @ParameterizedTest
    @CsvSource({
        // Über Mitternacht
        "22:00, 07:00, 21:59, false",
        "22:00, 07:00, 22:00, true",
        "22:00, 07:00, 00:00, true",
        "22:00, 07:00, 06:59, true",
        "22:00, 07:00, 07:00, false",
        // Am selben Tag
        "09:00, 17:00, 08:59, false",
        "09:00, 17:00, 09:00, true",
        "09:00, 17:00, 17:00, false",
        // Keine
        ", , 03:00, false"
    })
    void ruhezeit(LocalTime von, LocalTime bis, LocalTime jetzt, boolean ruht) {
        assertThat(new Weckeinstellung(MAC, 3, null, null, von, bis, null).ruht(jetzt))
                .isEqualTo(ruht);
    }

    @ParameterizedTest
    @CsvSource({
        "0, 10, 18:00, , ",
        "16, 10, 18:00, , ",
        "3, 0, 18:00, , ",
        "3, 10, , , ",
        "3, , 18:00, , ",
        "3, 10, 18 Uhr, , ",
        "3, 10, 18:00, 22:00, ",
        "3, 10, 18:00, , 07:00",
        "3, 10, 18:00, 07:00, 07:00",
        // Der Termin käme nie.
        "3, 10, 23:00, 22:00, 07:00"
    })
    void passtNichtZusammen(int minuten, Integer ab, String taeglichUm, String von, String bis) {
        assertThatExceptionOfType(Abgelehnt.class)
                .isThrownBy(
                        () -> Weckeinstellungen.pruefe(new Weckangaben(MAC, minuten, ab, taeglichUm, von, bis, null)));
    }

    @Test
    void ohneAufgabenUndRuhezeit() {
        assertThat(Weckeinstellungen.pruefe(nurFragen(MAC)))
                .isEqualTo(new Weckeinstellung(MAC, 3, null, null, null, null, null));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 241})
    void nachlaufHatGrenzen(int minuten) {
        assertThatExceptionOfType(Abgelehnt.class)
                .isThrownBy(() -> Weckeinstellungen.pruefe(new Weckangaben(MAC, 3, null, null, null, null, minuten)));
    }

    private static Weckangaben nurFragen(String mac) {
        return new Weckangaben(mac, 3, null, null, null, null, null);
    }
}
