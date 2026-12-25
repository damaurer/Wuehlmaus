package io.github.damaurer.wuehlmaus.postfaecher;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.postfaecher.Uebersprungene.Grund;
import io.github.damaurer.wuehlmaus.testsatz.Testdokument;
import io.github.damaurer.wuehlmaus.testsatz.Testsatz;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

class WerbeerkennungTest {

    /** Steht in Rechnungen großer Händler unter dem eigentlichen Text. */
    private static final String FUSSZEILE =
            "\n\nJetzt Newsletter abonnieren und 10 % Rabatt sichern! Unsere aktuellen Angebote findest du im Katalog.";

    static List<Testdokument> dokumente() {
        return Testsatz.dokumente();
    }

    static List<Testdokument> rechnungen() {
        return Testsatz.dokumente().stream()
                .filter(dokument -> dokument.art().equals("Rechnung"))
                .toList();
    }

    @Test
    void esGibtRechnungenZumPruefen() {
        assertThat(rechnungen()).hasSizeGreaterThan(5);
    }

    /** Mit einem Betreff und einem Namen, die nichts verraten. */
    @ParameterizedTest
    @MethodSource("dokumente")
    void keinTestdokumentImAnhangWirdUebersprungen(Testdokument dokument) {
        String text = "Guten Tag, im Anhang finden Sie Ihr Dokument.";
        for (boolean newsletter : List.of(true, false)) {
            assertThat(Werbeerkennung.grund(dokument.absender(), text, List.of("20251103_4711.pdf"), 0, newsletter))
                    .isEmpty();
            assertThat(Werbeerkennung.grund("Ihre " + dokument.art(), text, List.of("a.pdf"), 0, newsletter))
                    .isEmpty();
        }
    }

    /** Als Text in der E-Mail, mit allen Kennzeichen eines Newsletters und Werbung darunter. */
    @ParameterizedTest
    @MethodSource("rechnungen")
    void keineTestrechnungWirdUebersprungen(Testdokument rechnung) {
        String text = rechnung.text() + FUSSZEILE;
        for (String betreff : List.of("Ihre Rechnung", "Nachricht von " + rechnung.absender())) {
            assertThat(Werbeerkennung.grund(betreff, text, List.of(), 0, true)).isEmpty();
        }
        assertThat(Werbeerkennung.grund(
                        "Ihre Rechnung", "Alles Weitere im Anhang." + FUSSZEILE, List.of("a.pdf"), 0, true))
                .isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            Neues im Herbst               | Schuhe 19,99 €, Taschen 29,99 €                               |                    | true  | NEWSLETTER
            Herbstneuheiten               | Bestell-Nr. 4711 nur 9,99 €, Bestell-Nr. 4712 nur 19,99 €     |                    | true  | NEWSLETTER
            Unser Katalog ist da          | Viel Spaß beim Blättern                                       | Herbst.pdf         | true  | NEWSLETTER
            Post vom Möbelhaus            | Jetzt 20 % Rabatt sichern!                                    | Heft_11.pdf        | true  | NEWSLETTER
            Jetzt Tickets sichern         | Karten ab 49,90 €                                             |                    | false | WERBUNG
            20 % auf alles                | Nur heute!                                                    |                    | false | WERBUNG
            Hallo                         | Schau mal                                                     | Unser_Prospekt.pdf | false | WERBUNG
            Hallo                         | Kommst du am Freitag?                                         |                    | false | KEIN_BELEG
            Einladung zum Elternabend     | Liebe Eltern, alles Weitere im Anhang.                        | Elternbrief.pdf    | true  |
            20 % Rabatt auf Ihren Einkauf | Anbei erhalten Sie wie gewünscht Ihre Rechnung.               | 4711.pdf           | true  |
            Deine Tickets                 | Buchungscode: X7K9Q2, 49,90 €                                 |                    | true  |
            Danke für deinen Einkauf      | Bestellnummer: 304-123, Summe 49,90 €. Jetzt 10 % Rabatt!     |                    | true  |
            Unser Angebot für Ihr Dach    | Wie besprochen, 4.200,00 €                                    | Angebot.pdf        | false |
            Wertpapierprospekt            | Zu Ihrem Depot                                                | Depot.pdf          | false |
            """)
    void inhaltUndKennzeichenEntscheidenGemeinsam(
            String betreff, String text, @Nullable String anhang, boolean newsletter, @Nullable Grund grund) {
        List<String> anhaenge = anhang == null ? List.of() : List.of(anhang);
        assertThat(Werbeerkennung.grund(betreff, text, anhaenge, 0, newsletter).orElse(null))
                .isEqualTo(grund);
    }

    @Test
    void einUnlesbarerAnhangBleibtNichtUnbemerkt() {
        assertThat(Werbeerkennung.grund("Hallo", "Siehe Anhang", List.of(), 1, true))
                .isEmpty();
    }
}
