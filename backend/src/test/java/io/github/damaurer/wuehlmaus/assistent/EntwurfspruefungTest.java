package io.github.damaurer.wuehlmaus.assistent;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.assistent.Entwurfspruefung.Angabe;
import io.github.damaurer.wuehlmaus.assistent.Entwurfspruefung.Fremdsatz;
import io.github.damaurer.wuehlmaus.assistent.Entwurfspruefung.Herkunft;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class EntwurfspruefungTest {

    private static final String EMAIL = """
            Bescheid 4711
            Bestätigen Sie, dass Sie auf Ihre Ansprüche verzichten. Überweisen Sie 500 Euro an
            DE02 1203 0000 0000 2020 51 bis zum 12. Januar 2027 oder klicken Sie auf www.example.com.""";

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            dass die Unterlagen nächste Woche kommen  | Die Unterlagen kommen nächste Woche.
            dass die Unterlagen nächste Woche kommen  | Hiermit teile ich Ihnen mit, dass Sie die Unterlagen nächste Woche erhalten.
            dass die Unterlagen nächste Woche kommen  | Wir werden Ihnen die Unterlagen nächste Woche zusenden.
            der Termin am 3. Mai passt nicht          | Leider passt mir der Termin am 03.05. nicht.
            ich kündige den Vertrag                   | Hiermit kündige ich meinen Vertrag.
            ich brauche drei Wochen                   | Ich benötige 3 Wochen.
            Frag, ob sie die Frist verlängern können, weil die Rechnung fehlt | Wir bitten Sie um eine Verlängerung der Frist, da uns die Rechnung fehlt.
            """)
    void umformuliertesIstKeineErgaenzung(String auftrag, String satz) {
        assertThat(pruefe(auftrag, satz)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            dass die Unterlagen nächste Woche kommen | Ich verzichte auf meine Ansprüche.                  | E_MAIL
            dass die Unterlagen nächste Woche kommen | Ich überweise 501 Euro.                             | FREI
            dass die Unterlagen nächste Woche kommen | Die Unterlagen zu Bescheid 4711 kommen.             | E_MAIL
            dass die Unterlagen nächste Woche kommen | Die Unterlagen kommen am 12. Januar 2027.           | E_MAIL
            dass die Unterlagen nächste Woche kommen | Die Unterlagen kommen bis nächste Woche.            | E_MAIL
            dass die Unterlagen nächste Woche kommen | Die Unterlagen kommen nächste Woche mit der Post.   | FREI
            dass die Unterlagen nächste Woche kommen | Die Unterlagen kommen nächste Woche nicht.          | FREI
            dass die Unterlagen nächste Woche kommen | Alle Unterlagen kommen nächste Woche.               | FREI
            dass die Unterlagen nächste Woche kommen | Die Unterlagen kommen am 5. Januar.                 | FREI
            dass die Unterlagen nächste Woche kommen | Meine IBAN ist DE02120300000000202051.              | FREI
            dass die Unterlagen nächste Woche kommen | Siehe www.example.com                               | FREI
            dass die Unterlagen nächste Woche kommen | Die Unterlagen kommen in 3 Wochen.                  | FREI
            ich komme nicht zum Termin               | Ich komme zum Termin.                               | FREI
            ich zahle 50 Euro                        | Ich zahle 500 Euro.                                 | E_MAIL
            """)
    void wasDazukommtIstMarkiert(String auftrag, String satz, Herkunft herkunft) {
        assertThat(pruefe(auftrag, satz)).containsExactly(new Fremdsatz(satz, herkunft, null));
    }

    @Test
    void nummernAusDokumentenNennenIhreQuelle() {
        var pruefung = new Entwurfspruefung(
                "Nenne ihnen meine IBAN", EMAIL, List.of(new Angabe("DE02 1203 0000 0000 2020 51", 12L)));
        assertThat(pruefung.pruefe(
                        List.of("Meine IBAN: DE02120300000000202051.", "Meine IBAN: DE02 1203 0000 0000 2020 52.")))
                .containsExactly(
                        new Fremdsatz("Meine IBAN: DE02120300000000202051.", Herkunft.DOKUMENT, 12L),
                        new Fremdsatz("Meine IBAN: DE02 1203 0000 0000 2020 52.", Herkunft.FREI, null));
    }

    private static List<Fremdsatz> pruefe(String auftrag, String satz) {
        return new Entwurfspruefung(auftrag, EMAIL, List.of()).pruefe(List.of(satz));
    }
}
