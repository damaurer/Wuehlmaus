package io.github.damaurer.wuehlmaus.assistent;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class PasswortfilterTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
            Mein Passwort ist Sommer2024!                         | Mein Passwort ist *
            Passwort: geheim                                      | Passwort: *
            passwort=geheim, was nun?                             | passwort=*, was nun?
            Das WLAN-Passwort lautet Zaunkönig                    | Das WLAN-Passwort lautet *
            Das Passwort für den Router ist qY7-kk. Merk dir das. | Das Passwort für den Router ist * Merk dir das.
            Kennwort für die Post: ab12cd bitte merken            | Kennwort für die Post: * bitte merken
            Merk dir das Passwort „rote Katze am Zaun“            | Merk dir das Passwort *
            Netflix Passwort Katze77 merken                       | Netflix Passwort * merken
            Der WLAN-Schlüssel: 8812 3341                         | Der WLAN-Schlüssel: * 3341
            Die PIN ist 4711.                                     | Die PIN ist *.
            Meine EC-PIN: 0815                                    | Meine EC-PIN: *
            Nimm ftp://erika:abc@nas.example/scans                | Nimm ftp://erika:*@nas.example/scans
            Der Schlüssel sk-abcdefghijklmnop123 geht nicht       | Der Schlüssel * geht nicht
            Ändere mein Passwort auf Zaun7König!                  | Ändere mein Passwort auf *
            Passwort: eins1 und Passwort: zwei2                   | Passwort: * und Passwort: *
            """)
    void entferntOffensichtliche(String vorher, String nachher) {
        assertThat(Passwortfilter.bereinige(vorher)).isEqualTo(nachher.replace("*", Passwortfilter.ERSATZ));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Wo steht das Passwort für den Router?",
                "Wie lautet mein Passwort?",
                "Mein Passwort ist abgelaufen, was tun?",
                "Steht das Passwort auf Seite 2?",
                "Frage zum Passwort: Wo finde ich den Brief dazu?",
                "Gibt es einen Brief mit PIN von 2024?",
                "Wie lautet meine Steuernummer 99/815/08150?",
                "Wann läuft der Vertrag DE-2024-0815 aus?",
                "Rechnung vom 03.11.2025 über 487,36 €",
                "Schreib an erika@beispiel.example",
                "Ist Spinat gesund?"
            })
    void laesstNormaleFragenInRuhe(String frage) {
        assertThat(Passwortfilter.bereinige(frage)).isEqualTo(frage);
    }
}
