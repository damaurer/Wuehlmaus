package io.github.damaurer.wuehlmaus.kontobewegungen;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.kontobewegungen.Tabellenleser.Gelesen;
import io.github.damaurer.wuehlmaus.texte.Kontoexport;
import io.github.damaurer.wuehlmaus.texte.Kontoexport.Art;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Die Spalten heißen so wie bei diesen Banken, die Umsätze sind erfunden. */
class TabellenleserTest {

    private static final String IBAN = "DE02120300000000202051";

    /** Den Vorschlag soll man meistens nur noch bestätigen müssen. */
    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '~', textBlock = """
            Sparkasse ~ Auftragskonto;Buchungstag;Valutadatum;Buchungstext;Verwendungszweck;Beguenstigter/Zahlungspflichtiger;Kontonummer/IBAN;BIC (SWIFT-Code);Betrag;Waehrung;Info ~ DE89370400440532013000;03.11.26;03.11.26;FOLGELASTSCHRIFT;RE 4711;Stadtwerke;DE02120300000000202051;X;-85,00;EUR;Umsatz gebucht
            DKB ~ Buchungsdatum;Wertstellung;Status;Zahlungspflichtige*r;Zahlungsempfänger*in;Verwendungszweck;Umsatztyp;IBAN;Betrag (€);Gläubiger-ID ~ 03.11.26;03.11.26;Gebucht;Erika Muster;Stadtwerke;RE 4711;Ausgang;DE02120300000000202051;-85,00;
            ING ~ Buchung;Wertstellungsdatum;Auftraggeber/Empfänger;Buchungstext;Verwendungszweck;Saldo;Währung;Betrag;Währung;IBAN ~ 03.11.2026;03.11.2026;Stadtwerke;Lastschrift;RE 4711;1.234,56;EUR;-85,00;EUR;DE02120300000000202051
            Volksbank ~ Bezeichnung Auftragskonto;IBAN Auftragskonto;BIC Auftragskonto;Bankname Auftragskonto;Buchungstag;Valutadatum;Name Zahlungsbeteiligter;IBAN Zahlungsbeteiligter;Buchungstext;Verwendungszweck;Betrag;Waehrung;Saldo nach Buchung ~ Giro;DE89370400440532013000;X;VR;03.11.2026;03.11.2026;Stadtwerke;DE02120300000000202051;Lastschrift;RE 4711;-85,00;EUR;1234,56
            N26 ~ Booking Date;Value Date;Partner Name;Partner Iban;Type;Payment Reference;Account Name;Amount (EUR);Original Amount;Original Currency ~ 2026-11-03;2026-11-03;Stadtwerke;DE02120300000000202051;Debit Transfer;RE 4711;Main;-85.0;85.0;EUR
            Postbank ~ Buchungstag;Wert;Umsatzart;Begünstigter / Auftraggeber;Verwendungszweck;IBAN;Soll;Haben;Währung ~ 3.11.2026;3.11.2026;Lastschrift;Stadtwerke;RE 4711;DE02 1203 0000 0000 2020 51;-85,00;;EUR
            """)
    void vermutetDieSpaltenRichtig(String bank, String kopf, String zeile) {
        Gelesen gelesen = lies(kopf, zeile);

        assertThat(gelesen.uebersprungen()).isZero();
        assertThat(gelesen.umsaetze()).singleElement().satisfies(umsatz -> {
            assertThat(umsatz.tag()).isEqualTo("2026-11-03");
            assertThat(umsatz.betrag()).isEqualTo("-85.00");
            assertThat(umsatz.waehrung()).isEqualTo("EUR");
            assertThat(umsatz.name()).isEqualTo("Stadtwerke");
            assertThat(umsatz.iban()).isEqualTo(IBAN);
            assertThat(umsatz.zweck()).isEqualTo("RE 4711");
        });
    }

    @Test
    void einnahmenNennenDenZahler() {
        assertThat(lies(
                                "Buchungsdatum;Zahlungspflichtige*r;Zahlungsempfänger*in;Betrag (€)",
                                "28.11.26;Muster GmbH;Erika Muster;2.150,75")
                        .umsaetze())
                .singleElement()
                .satisfies(umsatz -> {
                    assertThat(umsatz.name()).isEqualTo("Muster GmbH");
                    assertThat(umsatz.betrag()).isEqualTo("2150.75");
                });
    }

    @Test
    void sollUndHabenInEigenenSpaltenOderAlsBuchstabe() {
        assertThat(betraege("Buchungstag;Name;Soll;Haben", "3.11.2026;A;85,00;", "3.11.2026;B;;12,50"))
                .containsExactly("-85.00", "12.50");
        assertThat(betraege("Buchungstag;Name;Umsatz;Soll/Haben", "3.11.2026;A;85,00;S", "3.11.2026;B;12,50;H"))
                .containsExactly("-85.00", "12.50");
    }

    /** „1.234“ ist hier mehr als tausend, dort etwas über eins. Das zeigen erst die anderen Zeilen. */
    @Test
    void erkenntDasKommaAnAllenZeilen() {
        String kopf = "Datum;Name;Betrag";
        assertThat(betraege(kopf, "3.11.2026;A;-1.234", "3.11.2026;B;-1.234.567,8", "3.11.2026;C;7,50 €"))
                .containsExactly("-1234.00", "-1234567.80", "7.50");
        assertThat(betraege(kopf, "3.11.2026;A;-1,234", "3.11.2026;B;-1,234.50", "3.11.2026;C;$ 7.50"))
                .containsExactly("-1234.00", "-1234.50", "7.50");
        assertThat(betraege(kopf, "3.11.2026;A;85,00-", "3.11.2026;B;\u221212,00", "3.11.2026;C;+1,00"))
                .containsExactly("-85.00", "-12.00", "1.00");
    }

    @Test
    void erkenntOhneNachfrageObDerMonatVornSteht() {
        String kopf = "Date;Name;Amount";
        assertThat(lies(kopf, "11/03/2026;A;-1.00", "11/28/2026;B;-2.00").umsaetze())
                .extracting(umsatz -> umsatz.tag().toString())
                .containsExactly("2026-11-03", "2026-11-28");
        assertThat(lies(kopf, "03/11/2026;A;-1.00", "28/11/2026;B;-2.00").umsaetze())
                .extracting(umsatz -> umsatz.tag().toString())
                .containsExactly("2026-11-03", "2026-11-28");
    }

    /** Vorgemerktes steht im nächsten Export noch einmal, dann oft mit anderem Tag. */
    @Test
    void ueberspringtWasNochNichtGebuchtIst() {
        Gelesen gelesen = lies(
                "Buchungstag;Name;Betrag;Info",
                "03.11.2026;A;-1,00;Umsatz gebucht",
                "04.11.2026;B;-2,00;Umsatz vorgemerkt",
                "offen;C;-3,00;",
                "05.11.2026;D;;",
                "31.02.2026;E;-5,00;");

        assertThat(gelesen.umsaetze()).extracting(Umsatz::name).containsExactly("A");
        assertThat(gelesen.uebersprungen()).isEqualTo(4);
    }

    @Test
    void ohneAngabeStehenKontoUndWaehrungImExport() {
        Kontoexport export = export("DE89370400440532013000", "Datum;Name;Umsatz in CHF", "03.11.2026;A;-1,00");

        assertThat(Tabellenleser.lies(
                                export, Spaltenwahl.vermute(export.zeilen().getFirst()))
                        .umsaetze())
                .singleElement()
                .satisfies(umsatz -> {
                    assertThat(umsatz.konto()).isEqualTo("DE89370400440532013000");
                    assertThat(umsatz.waehrung()).isEqualTo("CHF");
                });
    }

    private static List<String> betraege(String kopf, String... zeilen) {
        return lies(kopf, zeilen).umsaetze().stream()
                .map(umsatz -> umsatz.betrag().toPlainString())
                .toList();
    }

    private static Gelesen lies(String kopf, String... zeilen) {
        Kontoexport export = export("", kopf, zeilen);
        return Tabellenleser.lies(export, Spaltenwahl.vermute(export.zeilen().getFirst()));
    }

    private static Kontoexport export(String konto, String kopf, String... zeilen) {
        List<List<String>> alle = new java.util.ArrayList<>();
        alle.add(List.of(kopf.split(";")));
        for (String zeile : zeilen) {
            List<String> zellen = new java.util.ArrayList<>(Arrays.asList(zeile.split(";", -1)));
            while (zellen.size() < alle.getFirst().size()) {
                zellen.add("");
            }
            alle.add(zellen);
        }
        return new Kontoexport(Art.CSV, konto, alle);
    }
}
