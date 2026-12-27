package io.github.damaurer.wuehlmaus.kaeufe;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.kaeufe.Kaeufe.Unterlagenart;
import io.github.damaurer.wuehlmaus.kaeufe.Kaufregeln.Merkmale;
import io.github.damaurer.wuehlmaus.kaeufe.Kaufregeln.Naehe;
import io.github.damaurer.wuehlmaus.kaeufe.Kaufregeln.Ware;
import io.github.damaurer.wuehlmaus.testsatz.Testdokument;
import io.github.damaurer.wuehlmaus.testsatz.Testsatz;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class KaufregelnTest {

    @Test
    void erkenntDieKaeufeImTestsatzUndSonstNichts() {
        Map<String, String> erkannte = new LinkedHashMap<>();
        for (Testdokument dokument : Testsatz.dokumente()) {
            Merkmale merkmale = new Merkmale(dokument.art(), "Dokument", String.join("\n", dokument.seiten()));
            if (Kaufregeln.istKauf(merkmale)) {
                erkannte.put(dokument.name(), Kaufregeln.ware(merkmale).name());
            }
            assertThat(Kaufregeln.unterlage(merkmale)).as(dokument.name()).isNull();
        }
        assertThat(erkannte)
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        "waschmaschine", "Waschmaschine Schleuderix 8 kg",
                        "laptop-jonas", "Notebook Wühlbook 14",
                        "fahrrad-jonas", "Trekkingrad Waldläufer, Rahmenhöhe 58",
                        "schreibtisch-mira", "Schreibtisch Eiche 140 x 70 cm",
                        "autokauf", "Kleinwagen Typ Hoppel 1.2"));
    }

    @Test
    void nenntAllesWasManBehaelt() {
        Ware ware = Kaufregeln.ware(new Merkmale("Rechnung", "Rechnung", """
                1 Kaffeevollautomat Bohnix 299,00 €
                2 x Stehlampe Leuchtfix 2 39,00 78,00
                Kaffeebohnen 12,90
                Versand Waschmaschine 5,00
                """));
        assertThat(ware).isEqualTo(new Ware("Kaffeevollautomat Bohnix", List.of("Stehlampe Leuchtfix")));
    }

    @Test
    void liestDiePositionenEinerERechnung() {
        assertThat(Kaufregeln.ware(new Merkmale("Rechnung", "Rechnung", """
                Positionen

                1. Notebook Beispiel 14
                Mit deutscher Tastatur
                Menge: 1 Stück
                Einzelpreis: 899,00 EUR
                Nettobetrag: 899,00 EUR

                2. Versand
                Menge: 1 Stück
                Nettobetrag: 4,90 EUR
                """)))
                .isEqualTo(new Ware("Notebook Beispiel 14", List.of()));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            Rechnung  | Miete für Kopierer und Drucker im Abrechnungszeitraum 2024\\nDrucker 20,00
            Rechnung  | Reparatur Waschmaschine 120,00
            Rechnung  | Automatische Abfüllung, praktisch verpackt 12,00
            Quittung  | Brot 3,20
            Brief     | Waschmaschine 499,00
            Vertrag   | Mietvertrag über einen Laptop
            Vertrag   | Kaufvertrag über ein Grundstück
            """)
    void anderesIstKeinKauf(String art, String text) {
        assertThat(Kaufregeln.istKauf(new Merkmale(art, "Dokument", text.replace("\\n", "\n"))))
                .isFalse();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "-", textBlock = """
            Sonstiges | Bedienungsanleitung Schleuderix      | -                                   | ANLEITUNG
            -         | Schleuderix                          | Montageanleitung                    | ANLEITUNG
            Brief     | Garantiekarte                        | -                                   | GARANTIEKARTE
            Brief     | Schreiben                            | Die Bedienungsanleitung liegt diesem Brief bei, wir bitten um Beachtung. | -
            Rechnung  | Rechnung mit Garantieschein          | -                                   | -
            """)
    void erkenntUnterlagen(String art, String titel, String text, Unterlagenart erwartet) {
        assertThat(Kaufregeln.unterlage(new Merkmale(art, titel, text == null ? "" : text)))
                .isEqualTo(erwartet);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            Bedienungsanleitung Waschautomat Schleuderix |                      | SICHER
            Bedienungsanleitung Waschmaschine            |                      | VIELLEICHT
            Garantiekarte Schleuderix                    |                      | VIELLEICHT
            Garantiekarte                                | Seriennummer: SX8-0024-77193 | SICHER
            Garantiekarte Waschmaschine Schleuderix      | Seriennummer: SX8-9999-11111 | KEINE
            Bedienungsanleitung Geschirrspüler Schleuderix |                    | KEINE
            Handbuch Fernseher                           |                      | KEINE
            """)
    void findetHerausObDieUnterlagePasst(String titel, String text, Naehe erwartet) {
        var kauf = Kaufregeln.kennzeichen(
                new Ware("Waschmaschine Schleuderix 8 kg", List.of()), "Seriennummer: SX8-0024-77193\n");
        var unterlage = Kaufregeln.kennzeichenUnterlage(new Merkmale("Sonstiges", titel, text == null ? "" : text));
        assertThat(Kaufregeln.naehe(kauf, unterlage)).isEqualTo(erwartet);
    }

    @ParameterizedTest
    @CsvSource({
        "Waschmaschine, Waschautomat Schleuderix, true",
        "Laptop, Notebook Wühlbook 14, true",
        "Rad, Trekkingrad Waldläufer, true",
        "Auto, Kleinwagen Typ Hoppel, true",
        "Schleuderix, Waschautomat Schleuderix, true",
        "Lampen, Stehlampe Leuchtfix, true",
        "Kühlschrank, Waschautomat Schleuderix, false",
        "Tisch, Automatischer Bleistift, false"
    })
    void verstehtAndereNamenDafuer(String gefragt, String name, boolean erwartet) {
        Set<String> woerter = Warenwoerter.woerter(name);
        assertThat(Warenwoerter.passt(gefragt, woerter, Warenwoerter.dinge(woerter)))
                .isEqualTo(erwartet);
    }
}
