package io.github.damaurer.wuehlmaus.assistent;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class UmbenennungTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '~', textBlock = """
            Benenne Dokument 12 in „Mietvertrag“ um            | 12 |               | Mietvertrag
            Benenne Dokument Nr. 12 in Mietvertrag um.         | 12 |               | Mietvertrag
            Kannst du bitte Nummer 7 in "Alte Miete" umbenennen? | 7 |              | Alte Miete
            Benenne den Mietvertrag in Mietvertrag Bonn um     |    | Mietvertrag   | Mietvertrag Bonn
            Bitte benenne „Brief in der Akte“ in „Brief“ um!   |    | Brief in der Akte | Brief
            Benenne meinen Brief in der Akte in „Zu Hause“ um  |    | Brief in der Akte | Zu Hause
            benenne den Brief um in Brief vom Amt              |    | Brief         | Brief vom Amt
            Nenne es bitte in Hausrat 2025 um                  |    |               | Hausrat 2025
            Benenne das Dokument in Rechnung um                |    |               | Rechnung
            Ändere den Titel von Dokument 3 auf Kfz-Steuer     | 3  |               | Kfz-Steuer
            Ändere den Titel in Kfz-Steuer                     |    |               | Kfz-Steuer
            Kannst du den Titel vom Scan 004 in „Zeugnis“ ändern | |  Scan 004     | Zeugnis
            Benenne den Mietvertrag um                         |    | Mietvertrag   |
            """)
    void auftraegeWerdenErkannt(String nachricht, Long nummer, String bisher, String neu) {
        assertThat(Umbenennung.aus(nachricht)).isEqualTo(new Umbenennung(nummer, bisher, neu));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Nenne mir den Betrag in Euro",
                "Wie kann ich ein Dokument in der App umbenennen?",
                "Kann ich Dokument 12 in Miete umbenennen?",
                "Welchen Titel hat Dokument 12?",
                "Wie hoch ist die Miete in Bonn?",
                "Was ändert sich im Mietvertrag?",
                "Hallo"
            })
    void allesAndereNicht(String nachricht) {
        assertThat(Umbenennung.aus(nachricht)).isNull();
    }

    @Test
    void auchEineSehrLangeNachrichtDauertNichtLange() {
        assertThat(Umbenennung.aus("Benenne " + "in um zu ".repeat(440))).isNotNull();
        assertThat(Umbenennung.aus("bitte ".repeat(660))).isNull();
    }
}
