package io.github.damaurer.wuehlmaus.fakten;

import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.testsatz.Testdokument;
import io.github.damaurer.wuehlmaus.testsatz.Testsatz;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class VertragsmusterTest {

    /** Alles, was im Testsatz mehr sagt als eine Nummer. */
    private static final Map<String, String> ERWARTET = Map.ofEntries(
            entry("arbeitsvertrag-jonas", "EINNAHME 3480.00 MONAT, BEGINN 2018-09-01, FRIST 3 MONATE QUARTALSENDE"),
            entry("arbeitsvertrag-mira", "EINNAHME 2280.00 MONAT, BEGINN 2020-11-01, FRIST 3 MONATE QUARTALSENDE"),
            entry("berufsunfaehigkeit-jonas", "NUMMER BU8341207, KOSTEN 58.73 MONAT, BEGINN 2019-11-01"),
            entry("darlehen-kueche", "NUMMER 6001183342, KOSTEN 183.42 MONAT, LAUFZEIT 48"),
            entry("gehaltserhoehung-jonas", "EINNAHME 4480.00 MONAT"),
            entry("girokonto-jonas", "KOSTEN 4.90 MONAT"),
            entry(
                    "gitarrenunterricht",
                    "NUMMER TL2025031, KOSTEN 47.50 MONAT, BEGINN 2025-03-01, FRIST 6 WOCHEN TERMIN 07-31"),
            entry("haftpflichtversicherung", "NUMMER PH55103321, KOSTEN 62.90 JAHR, BEGINN 2022-02-01"),
            entry(
                    "hausratversicherung",
                    "NUMMER HR20449017, KOSTEN 118.40 JAHR, BEGINN 2023-05-01, VERLAENGERUNG 12,"
                            + " FRIST 3 MONATE LAUFZEITENDE"),
            entry("internetanschluss", "KUNDE BF1002331, KOSTEN 39.95 MONAT, BEGINN 2023-08-01, LAUFZEIT 24"),
            entry("kfz-steuer", "KOSTEN 68.00 JAHR"),
            entry("kfz-versicherung-2024", "NUMMER KFZ77331180B, KOSTEN 431.72 JAHR, KUENDIGUNGSTAG 2023-11-30"),
            entry("kfz-versicherung-2025", "NUMMER KFZ77331180B, KOSTEN 455.10 JAHR, KUENDIGUNGSTAG 2024-11-30"),
            entry("kfz-versicherung-2026", "NUMMER KFZ77331180B, KOSTEN 487.36 JAHR, KUENDIGUNGSTAG 2025-11-30"),
            entry(
                    "klavierunterricht",
                    "NUMMER TL2025118, KOSTEN 54.00 MONAT, BEGINN 2025-09-01, FRIST 6 WOCHEN TERMIN 01-31 07-31"),
            entry("kuendigung-mobilfunk-mira", "NUMMER BFM118020, ENDE 2025-02-28"),
            entry("mieterhoehung-2025", "NUMMER LH041207, KOSTEN 1145.00 MONAT"),
            entry(
                    "mietvertrag",
                    "NUMMER LH041207, KOSTEN 1100.00 MONAT, BEGINN 2021-05-01, LAUFZEIT 0,"
                            + " FRIST 3 MONATE MONATSENDE"),
            entry(
                    "mobilfunk-jonas",
                    "NUMMER BFM204418, KOSTEN 14.99 MONAT, BEGINN 2024-06-15, LAUFZEIT 24, FRIST 1 MONATE JEDERZEIT"),
            entry(
                    "mobilfunk-mira",
                    "NUMMER BFM219305, KOSTEN 19.99 MONAT, BEGINN 2025-03-01, LAUFZEIT 24, FRIST 1 MONATE JEDERZEIT"),
            entry("stromabrechnung-2022", "KUNDE 5500123987, KOSTEN 88.00 MONAT"),
            entry("stromabrechnung-2023", "KUNDE 5500123987, KOSTEN 100.00 MONAT"),
            entry("stromabrechnung-2024", "KUNDE 5500123987, KOSTEN 98.00 MONAT"),
            entry("turnverein-aufnahme", "NUMMER TV3307, KOSTEN 42.00 QUARTAL, FRIST 6 WOCHEN TERMIN 06-30 12-31"),
            entry("zahnzusatz-mira", "NUMMER ZZ30906614, KOSTEN 21.35 MONAT, BEGINN 2024-09-01"),
            entry("zwischenzeugnis-mira", "BEGINN 2020-11-01"));

    @Test
    void findetImTestsatzAllesUndNichtsFalsches() {
        Map<String, String> gefunden = new LinkedHashMap<>();
        for (Testdokument dokument : Testsatz.dokumente()) {
            List<Seite> seiten = new ArrayList<>();
            dokument.seiten().forEach(text -> seiten.add(new Seite(seiten.size() + 1, text)));
            List<Fakt> fakten = Vertragsmuster.in(seiten);
            assertThat(fakten)
                    .allSatisfy(fakt -> assertThat(
                                    seiten.get(fakt.seite() - 1).text().substring(fakt.anfang(), fakt.ende()))
                            .isEqualTo(fakt.wert()));
            if (fakten.stream().anyMatch(fakt -> !fakt.vergleichswert().matches("(?:NUMMER|KUNDE) .*"))) {
                gefunden.put(dokument.name(), String.join(", ", werte(fakten)));
            }
        }
        assertThat(gefunden).containsExactlyInAnyOrderEntriesOf(ERWARTET);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    Der monatliche Grundpreis beträgt 39,95 €.                                 | KOSTEN 39.95 MONAT
                    Tarif L für 1.029,90 €/Monat                                               | KOSTEN 1029.90 MONAT
                    Beitrag: 12 EUR mtl.                                                       | KOSTEN 12.00 MONAT
                    Sie zahlen 25,00 Euro alle vier Wochen                                     | KOSTEN 25.00 VIER_WOCHEN
                    Vierteljährlicher Beitrag 30,00 EUR                                        | KOSTEN 30.00 QUARTAL
                    Die Prämie von 240,00 EUR ist halbjährlich zu zahlen, das sind 40,00 EUR monatlich. | KOSTEN 40.00 MONAT
                    Beitrag 120,00 EUR im Jahr, das sind 10,00 EUR im Monat                    | KOSTEN 120.00 JAHR
                    Grundmiete 800,00 EUR im Monat, Gesamtmiete 950,00 EUR im Monat            | KOSTEN 950.00 MONAT
                    Statt bisher 9,99 € zahlen Sie künftig 12,99 € monatlich                   | KOSTEN 12.99 MONAT
                    Monatlich 9,99 €, Anschluss einmalig 39,99 €                               | KOSTEN 9.99 MONAT
                    Die Mindestvertragslaufzeit beträgt 12 Monate.                             | LAUFZEIT 12
                    Es gilt eine 24-monatige Mindestlaufzeit.                                  | LAUFZEIT 24
                    Der Vertrag wird für die Dauer von zwei Jahren geschlossen.                | LAUFZEIT 24
                    Die Mitgliedschaft verlängert sich um jeweils ein weiteres Jahr.           | VERLAENGERUNG 12
                    Er verlängert sich um weitere 6 Monate.                                    | VERLAENGERUNG 6
                    Danach verlängert er sich auf unbestimmte Zeit.                            | VERLAENGERUNG 0
                    Die Kündigungsfrist beträgt vier Wochen zum Monatsende.                    | FRIST 4 WOCHEN MONATSENDE
                    Kündigungsfrist: 14 Tage                                                   | FRIST 14 TAGE
                    Kündbar mit einer Frist von 3 Monaten zum Ende der Vertragslaufzeit.       | FRIST 3 MONATE LAUFZEITENDE
                    Eine Kündigung ist mit sechs Wochen Frist zum Ende des Kalenderjahres möglich. Kündigung: 6 Wochen zum Jahresende | FRIST 6 WOCHEN JAHRESENDE
                    Das Abo ist monatlich kündbar.                                             | FRIST 0 TAGE MONATSENDE
                    Es ist jederzeit kündbar.                                                  | FRIST 0 TAGE JEDERZEIT
                    Sie können spätestens am 30.11.2026 kündigen.                              | KUENDIGUNGSTAG 2026-11-30
                    Ihre Kündigung zum 31.12.2026 ist wirksam.                                 | ENDE 2026-12-31
                    Der Vertrag endet am 31. März 2027.                                        | ENDE 2027-03-31
                    Vertragsbeginn: 1. April 2026                                              | BEGINN 2026-04-01
                    Policennummer AB 123/456                                                   | NUMMER AB123456
                    """)
    void verstehtVieleSchreibweisen(String text, String erwartet) {
        assertThat(werte(Vertragsmuster.in(List.of(new Seite(1, text))))).contains(erwartet);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Tarif S 9,99 € monatlich, Tarif L 19,99 € monatlich",
                "Wir erstatten bis zu 120,00 EUR im Jahr.",
                "Effektiver Jahreszins 4,90 %",
                "Der Anbieter kann den Vertrag mit einer Frist von 3 Monaten kündigen.",
                "Das Recht zur fristlosen Kündigung nach zwei Monaten Verzug bleibt.",
                "Bei einer Preiserhöhung können Sie innerhalb von 6 Wochen kündigen.",
                "Sie können den Vertrag binnen 14 Tagen widerrufen.",
                "Vertragsbeginn: 01.04.2026 Vertragsbeginn: 01.05.2026",
                "Vertragsnummer: folgt",
            })
    void laesstWegWasNichtFeststeht(String text) {
        assertThat(werte(Vertragsmuster.in(List.of(new Seite(1, text))))).isEmpty();
    }

    private static List<String> werte(List<Fakt> fakten) {
        return fakten.stream().map(Fakt::vergleichswert).toList();
    }
}
