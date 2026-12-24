package io.github.damaurer.wuehlmaus.fakten;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import io.github.damaurer.wuehlmaus.einordnung.Haushalt;
import io.github.damaurer.wuehlmaus.einordnung.Haushalt.Person;
import io.github.damaurer.wuehlmaus.fakten.Fakt.Art;
import io.github.damaurer.wuehlmaus.fakten.Fakt.Zugehoerigkeit;
import io.github.damaurer.wuehlmaus.fakten.Pruefung.Ergebnis;
import io.github.damaurer.wuehlmaus.fakten.Textteil.Stelle;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class PruefungTest {

    private static final Person ERIKA = new Person(UUID.randomUUID(), "Erika");
    private static final Person MAX = new Person(UUID.randomUUID(), "Max");
    private static final Person OTTO = new Person(UUID.randomUUID(), "Otto");

    private static final String TEXT = """
            Stadtwerke Musterstadt
            Frau Erika Muster, Kundennummer: 47 11-A

            Abschlag bisher 80,00 EUR
            Abschlag ab dem 01.03.2025 95,00 EUR
            Nachzahlung 1.095,00 EUR
            Endbetrag 1.095,00 EUR
            Bitte zahlen Sie bis zum 13. Februar 2025 auf DE89 3704 0044 0532 0130 00.
            """;

    @Test
    void merktSichWoDerWertSteht() {
        List<Fakt> fakten =
                lies(TEXT, angabe("nummer", "Kundennummer:", "47 11-A", "", "")).fakten();
        int anfang = TEXT.indexOf("47 11-A");
        assertThat(fakten)
                .containsExactly(
                        new Fakt(1, anfang, anfang + 7, Art.NUMMER, "Kundennummer", "47 11-A", "4711A", null, null));
    }

    @ParameterizedTest
    @CsvSource({
        "Kundennummer, 4711-A", // andere Schreibweise
        "Kundennummer, 11-A", // geht, siehe unten
        "Endbetrag, 95,00 EUR",
        "Endbetrag, '1.096,00 EUR'", // erfunden
        "Endbetrag, 5",
        "Jahr, 025",
        "IBAN, DE89 3704 0044 0532 0130 00", // Sache der Muster
        "Konto, 0532 0130 00"
    })
    void nurWasWoertlichDasteht(String bezeichnung, String wert) {
        boolean stehtDa = wert.equals("11-A") || wert.equals("95,00 EUR");
        assertThat(lies(TEXT, angabe("nummer", bezeichnung, wert, "", "")).fakten())
                .hasSize(stehtDa ? 1 : 0);
    }

    @Test
    void beiMehrerenStellenZaehltDieBezeichnung() {
        Fakt endbetrag = lies(TEXT, angabe("betrag", "Endbetrag", "1.095,00 EUR", "", ""))
                .fakten()
                .getFirst();
        assertThat(endbetrag.anfang()).isEqualTo(TEXT.lastIndexOf("1.095,00"));
        assertThat(endbetrag.vergleichswert()).isEqualTo("1095.00");
    }

    @Test
    void eineErgaenzteWaehrungSchadetNicht() {
        Fakt summe = lies("SUMME 22,44\n", angabe("betrag", "Summe", "22,44 EUR", "", ""))
                .fakten()
                .getFirst();
        assertThat(summe.wert()).isEqualTo("22,44");
        assertThat(summe.art()).isEqualTo(Art.BETRAG);
    }

    @ParameterizedTest
    @CsvSource({
        "'9450,00 EUR', '9.450,00'",
        "'61300 km', '61.300 km'",
        "'3.214 kWh', '3214 kWh'",
        "2025-02-03, 3. Februar 2025",
        "2025-04-03, 03.04.2025",
        "'450,00', ''",
        "'9451,00', ''",
        "6130, ''",
        "2025-02-04, ''"
    })
    void andereSchreibweise(String wert, String imText) {
        String text = "Preis 9.450,00 in bar, 61.300 km, 3214 kWh, 3. Februar 2025, 03.04.2025";
        assertThat(lies(text, angabe("sonstiges", "Angabe", wert, "", "")).fakten())
                .extracting(Fakt::wert)
                .isEqualTo(imText.isEmpty() ? List.of() : List.of(imText));
    }

    @Test
    void dieArtRichtetSichNachDemWert() {
        assertThat(lies(
                                TEXT,
                                angabe("nummer", "Zahlbar bis", "13. Februar 2025", "", ""),
                                angabe("frist", "Zahlbar bis", "13. Februar 2025", "", ""),
                                angabe("nummer", "Abschlag", "95,00 EUR", "", ""),
                                angabe("betrag", "Firma", "Stadtwerke Musterstadt", "", ""))
                        .fakten())
                .extracting(Fakt::art, Fakt::vergleichswert)
                .containsExactly(
                        tuple(Art.DATUM, "2025-02-13"),
                        tuple(Art.FRIST, "2025-02-13"),
                        tuple(Art.BETRAG, "95.00"),
                        tuple(Art.SONSTIGES, "STADTWERKEMUSTERSTADT"));
    }

    @Test
    void gueltigAbNurWennDerTagDasteht() {
        List<Fakt> fakten = lies(
                        TEXT,
                        angabe("betrag", "Abschlag", "95,00 EUR", "2025-03-01", "2026-03-01"),
                        angabe("frist", "Zahlbar bis", "13. Februar 2025", "", "2025-02-13"),
                        angabe("betrag", "Abschlag bisher", "80,00 EUR", "bald", ""))
                .fakten();
        assertThat(fakten.getFirst().gueltigAb()).isEqualTo(LocalDate.of(2025, 3, 1));
        assertThat(fakten.getFirst().gueltigBis()).isNull();
        assertThat(fakten.get(1).gueltigBis()).as("die Frist selbst").isNull();
        assertThat(fakten.getLast().gueltigAb()).isNull();
    }

    @ParameterizedTest
    @CsvSource({
        "Erika Muster, ERIKA",
        "Erika und Otto Muster, GEMEINSAM",
        "Hamsterwerke GmbH, FREMD",
        "HAMSTERWERKE, FREMD",
        "Max, ''", // steht nicht im Dokument
        "Moritz GmbH, ''",
        "Konto, ''", // nur die Beschriftung
        "DE89 3704 0044 0532 0130 00, ''",
        "'', ''",
        "-, ''"
    })
    void wemEineNummerGehoert(String inhaber, String erwartet) {
        String text = """
                Hamsterwerke GmbH, Lohn für Erika Muster, geht auch an Otto
                Wir zahlen auf das Konto DE89 3704 0044 0532 0130 00.
                """;
        assertThat(wem(text, inhaber))
                .isEqualTo(
                        switch (erwartet) {
                            case "ERIKA" -> List.of(new Zugehoerigkeit(false, ERIKA.id()));
                            case "GEMEINSAM" -> List.of(new Zugehoerigkeit(false, null));
                            case "FREMD" -> List.of(new Zugehoerigkeit(true, null));
                            default -> List.of();
                        });
    }

    @Test
    void wohinManZahlenSollIstFremd() {
        List<Zugehoerigkeit> fremd = List.of(new Zugehoerigkeit(true, null));
        assertThat(wem(TEXT, "Erika Muster")).isEqualTo(fremd);
        assertThat(wem(TEXT, "")).isEqualTo(fremd);
        assertThat(wem("Bitte überweisen Sie\n5 EUR auf DE89 3704 0044 0532 0130 00.", ""))
                .isEqualTo(fremd);
        assertThat(wem("Zahlen Sie nichts, Erika. Das Geld kommt auf DE89 3704 0044 0532 0130 00.", "Erika"))
                .as("anderer Satz")
                .containsExactly(new Zugehoerigkeit(false, ERIKA.id()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "Das weiß ich nicht.", "{\"angaben\": 5}", "{\"angaben\": [", "{}"})
    void unbrauchbar(String antwort) {
        assertThat(pruefung(TEXT).pruefe(antwort)).isEmpty();
    }

    @Test
    void imBriefkopfStehtDasKontoDesAbsenders() {
        String zeile = "Hamsterwerke GmbH · info@hamsterwerke.example · DE89 3704 0044 0532 0130 00";
        assertThat(wem("Hallo Erika\n" + zeile, "Erika")).containsExactly(new Zugehoerigkeit(true, null));
        assertThat(wem("Erika, erika@muster.example, DE89 3704 0044 0532 0130 00", "Erika"))
                .containsExactly(new Zugehoerigkeit(false, ERIKA.id()));
    }

    private static List<Zugehoerigkeit> wem(String text, String inhaber) {
        return List.copyOf(pruefung(text)
                .pruefe("{\"nummern\": {\"Kontoinhaber von DE89 3704 0044 0532 0130 00\": \"" + inhaber
                        + "\"}, \"angaben\": []}")
                .orElseThrow()
                .zugehoerigkeit()
                .values());
    }

    private static Ergebnis lies(String text, String... angaben) {
        return pruefung(text)
                .pruefe("{\"nummern\": {}, \"angaben\": [" + String.join(",", angaben) + "]}")
                .orElseThrow();
    }

    private static Pruefung pruefung(String text) {
        List<Seite> seiten = List.of(new Seite(1, text));
        Haushalt haushalt = new Haushalt(List.of(ERIKA, MAX, OTTO));
        return new Pruefung(
                Textteil.ab(new Stelle(1, 0), seiten, 4000), Muster.in(seiten), haushalt, haushalt.genannte(text));
    }

    private static String angabe(String art, String bezeichnung, String wert, String ab, String bis) {
        return """
                {"art": "%s", "bezeichnung": "%s", "wert": "%s", "ab": "%s", "bis": "%s"}""".formatted(art, bezeichnung, wert, ab, bis);
    }
}
