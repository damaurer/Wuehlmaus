package io.github.damaurer.wuehlmaus.assistent;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Beleglage;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class AntwortpruefungTest {

    private static final String BELEG = """
            [1] Strom, gehört allen
            Seite 1:
            Rechnung vom 24.10.2025, Kundennummer 5500 123 987, Vertrag KFZ-7733-1180-B
            Verbrauch 3.214 kWh, Betrag 1.234,50 EUR, Abschlag 95,00 EUR, Rate 5 EUR
            IBAN DE39 0099 0001 4711 0056 78, Steuernummer 198/215/08154
            Nächste Prüfung: 07/2027. Garantie zwölf Monate. Beginn 18.30 Uhr, Ende 20 Uhr
            """;

    private static List<String> unbelegt(String antwort) {
        return new Zahlen(BELEG)
                .fehlende(antwort).stream()
                        .map(m -> antwort.substring(m.anfang(), m.ende()))
                        .toList();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Am 24. Oktober 2025 kam sie.",
                "Am 24.10. oder im Oktober 2025, also 2025.",
                "Im Okt. 2025, genau am 2025-10-24.",
                "Es waren 3214 kWh, also 3.214kWh.",
                "1234,5 € und 95 Euro, dazu 5 €.",
                "Kundennummer 5500123987.",
                "Vertrag KFZ 7733 1180 B, IBAN DE39009900014711005678.",
                "IBAN DE39 0099 0001 4711 0056 78 [1].",
                "Die Steuernummer lautet 198/215/08154.",
                "Im Juli 2027, nach 12 Monaten.",
                "Um 18:30 Uhr bis 20:00 Uhr.",
                "Es gibt 3 Möglichkeiten:\n1. Strom\n2. Gas [7]",
                "Im Mai war nichts."
            })
    void gleicheAngabenGeltenInJederSchreibweiseAlsBelegt(String antwort) {
        assertThat(unbelegt(antwort)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "Am 25. Oktober 2025. | 25. Oktober 2025",
                "Im Juli 2028. | Juli 2028",
                "Es waren 3.215 kWh. | 3.215",
                "Kosten: 1.234,05 EUR | 1.234,05",
                "Nummer 5500123988 | 5500123988",
                "Nur 471 davon | 471",
                "IBAN DE39 0099 0001 4711 0065 78 | DE39 0099 0001 4711 0065 78",
                "Vertrag KFZ-7733-1180-C | KFZ-7733-1180-C",
                "Steuernummer 198/215/08155 | 198/215/08155",
                "Das sind 30 Tage | 30",
                "Es kostet 7 € | 7",
                "Um 19:30 Uhr | 19:30"
            })
    void eineAndereAngabeFaelltAuf(String antwort, String erwartet) {
        assertThat(unbelegt(antwort)).containsExactly(erwartet);
    }

    @Test
    void verweiseWerdenEinheitlichUndErfundeneFallenWeg() {
        Vorlage vorlage = new Vorlage(List.of("[1] Miete", "[2] Strom", ""));
        Antwortpruefung pruefung =
                Antwortpruefung.pruefe("Miete und Strom [1, 2]. Mehr [Dokument 2] nicht [3] [9].", vorlage, "");
        assertThat(pruefung.text()).isEqualTo("Miete und Strom [1][2]. Mehr [2] nicht.");
        assertThat(pruefung.quellen()).containsExactly(1, 2);
        assertThat(pruefung.beleglage()).isEqualTo(Beleglage.BELEGT);
    }

    @Test
    void einVerweisBleibtNurWoDieNummerAuchSteht() {
        Vorlage vorlage = new Vorlage(List.of("[1] Miete 700 EUR", "[2] Strom 50 EUR", "[3] Gas 50 EUR"));
        assertThat(Antwortpruefung.pruefe("Strom 50 EUR [1][2] [3], Miete 700 EUR [2].", vorlage, "")
                        .text())
                .isEqualTo("Strom 50 EUR [2][3], Miete 700 EUR [1].");
        // Eine unbelegte Nummer ändert nichts an den Verweisen.
        assertThat(Antwortpruefung.pruefe("Strom 60 EUR [2].", vorlage, "").text())
                .isEqualTo("Strom 60 EUR [2].");
    }

    @Test
    void ohneVerweisZaehltDasDokumentMitDenAngaben() {
        Vorlage vorlage = new Vorlage(List.of("[1] Miete 700 EUR für 2025", "[2] Strom 50 EUR für 2025"));
        assertThat(Antwortpruefung.pruefe("Es sind 50 EUR.", vorlage, "Strom 2025?")
                        .text())
                .isEqualTo("Es sind 50 EUR. [2]");
        // Das Jahr stand schon in der Frage und belegt nichts.
        assertThat(Antwortpruefung.pruefe("Das war 2025.", vorlage, "Strom 2025?")
                        .beleglage())
                .isEqualTo(Beleglage.OHNE_QUELLE);
        assertThat(Antwortpruefung.pruefe(Antwortpruefung.NICHTS_GEFUNDEN, vorlage, "")
                        .beleglage())
                .isEqualTo(Beleglage.NICHTS_GEFUNDEN);
        assertThat(Antwortpruefung.pruefe("Hallo!", Vorlage.LEER, "").beleglage())
                .isNull();
    }

    @Test
    void ohneTextstellenIstJedeNummerUnbelegt() {
        Antwortpruefung pruefung = Antwortpruefung.pruefe("  Sie lautet 4711 [1].", Vorlage.LEER, "Meine Nummer?");
        assertThat(pruefung.text()).isEqualTo("Sie lautet 4711.");
        assertThat(pruefung.unbelegt())
                .singleElement()
                .satisfies(marke -> assertThat(pruefung.text().substring(marke.anfang(), marke.ende()))
                        .isEqualTo("4711"));
    }
}
