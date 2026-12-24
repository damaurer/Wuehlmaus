package io.github.damaurer.wuehlmaus.assistent;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.fakten.Faktart;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class FaktfrageTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            Wie lautet meine Steuernummer?                          | STEUERNUMMER |
            wie ist nochmal meine steuer-nr.?                       | STEUERNUMMER |
            Steuernummer                                            | STEUERNUMMER |
            Kannst du mir bitte meine Steuernummer nennen?          | STEUERNUMMER |
            Schick mir bitte die Steuernummer                       | STEUERNUMMER |
            Wie lautet Steuernummer?                                | STEUERNUMMER |
            meine St.-Nr. bitte                                     | STEUERNUMMER |
            Wie lautet meine Steuer-Identifikationsnummer?          | STEUER_ID    |
            Was ist meine Steuer-ID?                                | STEUER_ID    |
            Ich brauche meine steuerliche Identifikationsnummer     | STEUER_ID    |
            Gib mir mal die IdNr.                                   | STEUER_ID    |
            Wie lautet unsere IBAN?                                 | IBAN         |
            Sag mir meine Kontonummer                               | IBAN         |
            Wie lautet meine Kundennummer?                          | NUMMER       | kundennummer
            Was ist meine Kunden-Nr.?                               | NUMMER       | kundennummer
            Wie lautet meine Rentenversicherungsnummer?             | NUMMER       | rentenversicherungsnummer
            """)
    void erkenntWelcheNummerGemeintIst(String frage, Faktart art, String bezeichnung) {
        assertThat(Faktfrage.aus(frage)).isEqualTo(new Faktfrage(art, bezeichnung, List.of(), false));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Was ist eine Steuernummer?",
                "Auf welchem Bescheid steht meine Steuernummer?",
                "Wie lautet die Steuernummer der Grabowerk GmbH?",
                "Wie lautet Linas Steuer-ID?",
                "Wie lautet die Steuernummer meiner Frau?",
                "Wie lautet die Umsatzsteuernummer?",
                "Wie lautet die Umsatzsteuer-Identifikationsnummer?",
                "Welche IBAN hat das Konto der Gärtnerei?",
                "Welche IBAN hat mein Tagesgeldkonto?",
                "Wie lautet meine IBAN bei der Sparkasse?",
                "Wie lautet meine Steuernummer und wann muss ich zahlen?",
                "Hat sich meine Steuernummer geändert?",
                "Wie lautet die Rechnungsnummer?",
                "Welche Vertragsnummer hat meine Kfz-Versicherung?",
                "Ist 12/345/67890 meine Steuernummer?",
                "Wie hoch war meine Miete?",
                "Meine Steuernummer und meine IBAN"
            })
    void allesAndereBleibtEineFrageAnDieDokumente(String frage) {
        assertThat(Faktfrage.aus(frage)).isNull();
    }

    @ParameterizedTest
    @CsvSource({
        "Wie lautet unsere Kundennummer bei den Stadtwerken?, Stadtwerke Musterhausen, true",
        "Meine Kundennummer bei der Stadtwerke Musterhausen GmbH, Stadtwerke Musterhausen GmbH, true",
        "Meine Kundennummer bei den Stadtwerken, Stadtbibliothek Musterhausen, false",
        "Meine Kundennummer bei den Stadtwerken,, false",
        "Meine Kundennummer, Stadtwerke Musterhausen, true"
    })
    void derAbsenderMussPassen(String frage, String absender, boolean passt) {
        assertThat(Faktfrage.aus(frage).passtZu(absender)).isEqualTo(passt);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Wie lautete meine alte Steuernummer?", "Welche Steuernummer hatte ich früher?"})
    void nachAelterenWertenLaesstSichFragen(String frage) {
        assertThat(Faktfrage.aus(frage).aeltere()).isTrue();
    }

    @ParameterizedTest
    @CsvSource({
        "Und die älteren?, true",
        "Welche hatte ich davor?, true",
        "Gibt es noch andere?, true",
        "Und meine?, false",
        "Und die alte Rechnung?, false"
    })
    void eineNachfrageKannNurAeltereWerteMeinen(String frage, boolean aeltere) {
        assertThat(Faktfrage.willAeltere(frage)).isEqualTo(aeltere);
    }
}
