package io.github.damaurer.wuehlmaus.postfaecher;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class BelegerkennungTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            Deine Bestellung ist da      | Bestellnummer: 304-1234567, Gesamtsumme 49,90 €        | true
            Ihre Rechnung                | Wir buchen 12,00 EUR ab.                               | true
            Buchungsbestätigung          | Buchungscode: X7K9Q2, gute Reise!                      | true
            Your receipt from Example    | Total: $ 9.99                                          | true
            Zahlungsbestätigung          | Betrag: 1.234,56 €                                     | true
            Nachricht für dich           | Gesamtbetrag: 1.234,56 €, wir buchen ihn ab.           | true
            Nur heute: Schuhe ab 19,99 € | Jetzt zugreifen! Schuhe 19,99 €, Taschen 29,99 €       | false
            Deine Rechnung ist online    | Melde dich in deinem Kundenkonto an.                   | false
            Neues vom Rechnungshof       | Der Bericht nennt 12,50 €.                             | false
            Freitag                      | Kommst du um 19.30 Uhr? Karten kosten 12 Euro.         | false
            """)
    void einBelegNenntMehrAlsEinenPreis(String betreff, String text, boolean beleg) {
        assertThat(Belegerkennung.istBeleg(betreff, text)).isEqualTo(beleg);
    }
}
