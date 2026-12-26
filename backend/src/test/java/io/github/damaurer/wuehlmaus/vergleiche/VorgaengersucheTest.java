package io.github.damaurer.wuehlmaus.vergleiche;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.dokumente.Absendernamen;
import io.github.damaurer.wuehlmaus.testsatz.Testsatz;
import io.github.damaurer.wuehlmaus.vergleiche.Abrechnungsabfrage.Textseite;
import io.github.damaurer.wuehlmaus.vergleiche.Abrechnungskopf.Zeitraum;
import io.github.damaurer.wuehlmaus.vergleiche.Vergleiche.Vergleichswert;
import io.github.damaurer.wuehlmaus.vergleiche.Vorgaengersuche.Abrechnung;
import io.github.damaurer.wuehlmaus.vergleiche.Vorgaengersuche.Paar;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Welche Abrechnungen zusammengehören und welche Werte daraus sich vergleichen lassen, nur aus dem Text. */
class VorgaengersucheTest {

    private long nummer;

    @Test
    void findetImTestsatzJedeReiheUndSonstNichts() {
        List<Abrechnung> alle = Testsatz.dokumente().stream()
                .flatMap(dokument -> abrechnung(
                        dokument.absender(),
                        dokument.ordner().split("/")[0],
                        dokument.name(),
                        dokument.datum(),
                        dokument.text())
                        .stream())
                .toList();

        assertThat(Vorgaengersuche.neueste(alle))
                .extracting(paar -> paar.vorige().titel() + " < " + paar.neue().titel())
                .containsExactlyInAnyOrder(
                        "gasabrechnung-2023 < gasabrechnung-2024",
                        "stromabrechnung-2023 < stromabrechnung-2024",
                        "nebenkosten-2023 < nebenkosten-2024",
                        "gebuehrenbescheid-2024 < gebuehrenbescheid-2025",
                        "kfz-versicherung-2025 < kfz-versicherung-2026",
                        "steuerbescheid-2023-jonas < steuerbescheid-2024-jonas",
                        "steuerbescheid-2023-mira < steuerbescheid-2024-mira");
    }

    @Test
    void vergleichtNurWasInBeidenSteht() {
        List<Vergleichswert> werte = vergleiche("""
                Heizkostenabrechnung 2025
                Heizung 1.300,00 EUR
                Grundsteuer 387,33 €
                Aufzug 12,00 EUR
                Müllabfuhr 90,00 EUR
                Wartung 50,00 EUR
                Wartung 70,00 EUR
                Verbrauch 11.000 kWh
                Preis 32,5 Cent je kWh
                Anteil 13,5 %
                Gesamtkosten 1.789,33 EUR
                Nachzahlung 400,00 EUR
                """, """
                Heizkostenabrechnung 2024
                Heizung 1.000,00 EUR
                Grundsteuer 387,33 EUR
                Aufzug 10,00 EUR
                Wartung 50,00 EUR
                Verbrauch 10.500 kWh
                Gesamtkosten 1.447,33 EUR
                Nachzahlung 100,00 EUR
                """);

        // 20 % mehr für den Aufzug sind nur 2 €. Eine Nachzahlung hängt vor allem von den Abschlägen ab.
        assertThat(werte)
                .extracting(wert -> wert.name() + " " + wert.prozent() + " " + wert.auffaellig())
                .containsExactly(
                        "Heizung 30 true",
                        "Grundsteuer 0 false",
                        "Aufzug 20 false",
                        "Verbrauch 5 false",
                        "Gesamtkosten 24 true",
                        "Nachzahlung 300 false");
        assertThat(werte)
                .filteredOn(Vergleichswert::hauptwert)
                .extracting(Vergleichswert::name)
                .containsExactly("Gesamtkosten");
    }

    @Test
    void verschiedenLangeZeitraeumeRechnetErAufDenTag() {
        List<Vergleichswert> werte = vergleiche("""
                Stromabrechnung
                Abrechnungszeitraum: 01.01.2025 - 31.12.2025
                Arbeitspreis 730,00 EUR
                """, """
                Stromabrechnung
                Abrechnungszeitraum: 1. Juli bis 31. Dezember 2024
                Arbeitspreis 368,00 EUR
                """);
        assertThat(werte).singleElement().satisfies(wert -> {
            assertThat(wert.prozent()).isZero();
            assertThat(wert.auffaellig()).isFalse();
        });
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    Abrechnung für die Zeit vom 15.03. bis 31.12.2024 | 2024-03-15 | 2024-12-31
                    Abrechnungszeitraum 01.10.23-30.09.24 | 2023-10-01 | 2024-09-30
                    Abrechnungszeitraum: 01.01.2024 - 31.12.2024, Ihr Nutzungszeitraum: 01.04.2024 - 31.12.2024 | 2024-04-01 | 2024-12-31
                    Abrechnungszeitraum 1. November bis 28. Februar 2025 | 2024-11-01 | 2025-02-28
                    Gültig vom 01.01.2024 bis 31.12.2024 | 2024-01-01 | 2024-12-31
                    """)
    void liestDenZeitraum(String zeile, LocalDate von, LocalDate bis) {
        assertThat(Abrechnungskopf.lies("Stromabrechnung\n" + zeile, ""))
                .map(Abrechnungskopf::zeitraum)
                .hasValue(new Zeitraum(von, bis));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Ihre Rechnung 2024",
                "Abrechnung August 2024",
                "Abrechnung 3. Quartal 2024",
                "Bescheid vom 12.03.2024",
                "Bescheid Nr. 2024-118",
                "Dieser Bescheid gilt für 2024.",
                "Vertrag 2024"
            })
    void ohneFestenZeitraumVergleichtErNichts(String zeile) {
        assertThat(Abrechnungskopf.lies(zeile, "")).isEmpty();
    }

    @Test
    void haeltVerschiedenesBeimSelbenAbsenderAuseinander() {
        Abrechnung gas = abrechnung("Gasabrechnung 2024\nVertragskonto: 700 448 210");
        assertThat(vorige(abrechnung("Stromabrechnung 2025"), gas)).isNull();
        assertThat(vorige(abrechnung("Gasabrechnung 2025\nVertragskonto: 700 999 999"), gas))
                .isNull();
        assertThat(vorige(abrechnung("Jahresabrechnung Erdgas 2025\nVertragskonto: 700448210"), gas))
                .isEqualTo(gas);
        assertThat(vorige(abrechnung("Abrechnung 2025\nVertragskonto: 700 448 210"), gas))
                .isEqualTo(gas);
        assertThat(vorige(abrechnung("Gasabrechnung 2027"), gas)).isNull();
        // Zwei Wohnungen beim selben Vermieter, ohne Nummer lässt sich nicht sagen, welche die richtige ist.
        assertThat(vorige(
                        abrechnung("Betriebskostenabrechnung 2025"),
                        abrechnung("Betriebskostenabrechnung 2024"),
                        abrechnung("Betriebskostenabrechnung 2024")))
                .isNull();
        Abrechnung korrektur = abrechnung("Berichtigte Abrechnung 2024", "Korrektur Betriebskostenabrechnung 2024");
        assertThat(vorige(
                        abrechnung("Betriebskostenabrechnung 2025"),
                        abrechnung("Betriebskostenabrechnung 2024"),
                        abrechnung("Betriebskostenabrechnung 2024", "Korrektur")))
                .extracting(Abrechnung::titel)
                .isEqualTo("Korrektur");
        assertThat(korrektur.zeitraum()).isEqualTo(Zeitraum.jahr(2024));
    }

    @Test
    void einQuartalVergleichtErMitDemselbenImVorjahr() {
        Abrechnung vorjahr = abrechnung("Wasserabrechnung\nZeitraum: 01.01.2024 bis 31.03.2024");
        Abrechnung davor = abrechnung("Wasserabrechnung\nZeitraum: 01.10.2024 bis 31.12.2024");
        assertThat(vorige(abrechnung("Wasserabrechnung\nZeitraum: 01.01.2025 bis 31.03.2025"), vorjahr, davor))
                .isEqualTo(vorjahr);
    }

    private static @Nullable Abrechnung vorige(Abrechnung neue, Abrechnung... andere) {
        return Vorgaengersuche.vorige(neue, List.of(andere)).orElse(null);
    }

    private List<Vergleichswert> vergleiche(String neue, String vorige) {
        return Gegenueberstellung.vergleiche(
                new Paar(abrechnung(neue), abrechnung(vorige)), seiten(neue), seiten(vorige));
    }

    private static List<Textseite> seiten(String... texte) {
        return IntStream.range(0, texte.length)
                .mapToObj(i -> new Textseite(UUID.randomUUID(), i + 1, texte[i], false))
                .toList();
    }

    private Abrechnung abrechnung(String text) {
        return abrechnung(text, "Scan");
    }

    private Abrechnung abrechnung(String text, String titel) {
        return abrechnung("Muster GmbH", "", titel, null, text).orElseThrow();
    }

    private Optional<Abrechnung> abrechnung(
            String absender, String besitz, String titel, @Nullable LocalDate tag, String text) {
        return Abrechnungskopf.lies(text, titel)
                .map(kopf -> new Abrechnung(
                        UUID.randomUUID(), ++nummer, Absendernamen.kern(absender), besitz, titel, tag, kopf));
    }
}
