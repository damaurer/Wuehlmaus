package io.github.damaurer.wuehlmaus.steuern;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.steuern.Belegregeln.Merkmale;
import io.github.damaurer.wuehlmaus.steuern.Belegregeln.Urteil;
import io.github.damaurer.wuehlmaus.testsatz.Testdokument;
import io.github.damaurer.wuehlmaus.testsatz.Testsatz;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class BelegregelnTest {

    @Test
    void erkenntDieBelegeImTestsatzUndSonstNichts() {
        Map<String, String> erkannte = new LinkedHashMap<>();
        for (Testdokument dokument : Testsatz.dokumente()) {
            Belegregeln.urteile(merkmale(dokument))
                    .ifPresent(urteil -> erkannte.put(
                            dokument.name(), urteil.thema() + (urteil.sicher() ? " sicher" : " vielleicht")));
        }
        assertThat(erkannte)
                .containsExactlyInAnyOrderEntriesOf(Map.ofEntries(
                        Map.entry("apotheke-maerz", "GESUNDHEIT vielleicht"),
                        Map.entry("apotheke-oktober", "GESUNDHEIT vielleicht"),
                        Map.entry("arztrechnung-jonas", "GESUNDHEIT vielleicht"),
                        Map.entry("gaertner-rechnung", "HANDWERKER sicher"),
                        Map.entry("kfz-versicherung-2024", "VERSICHERUNGEN sicher"),
                        Map.entry("kfz-versicherung-2025", "VERSICHERUNGEN sicher"),
                        Map.entry("kfz-versicherung-2026", "VERSICHERUNGEN sicher"),
                        Map.entry("laptop-jonas", "ARBEIT vielleicht"),
                        Map.entry("lohnsteuerbescheinigung-2024-jonas", "EINKOMMEN sicher"),
                        Map.entry("lohnsteuerbescheinigung-2024-mira", "EINKOMMEN sicher"),
                        Map.entry("nebenkosten-2022", "HANDWERKER vielleicht"),
                        Map.entry("nebenkosten-2023", "HANDWERKER vielleicht"),
                        Map.entry("nebenkosten-2024", "HANDWERKER vielleicht"),
                        Map.entry("schreibtisch-mira", "ARBEIT vielleicht"),
                        Map.entry("spende-turnverein-2025", "SPENDEN sicher"),
                        Map.entry("steuerbescheinigung-2024-mira", "KAPITAL sicher"),
                        Map.entry("zahnarzt-lina", "GESUNDHEIT vielleicht"),
                        Map.entry("zahnarzt-mira", "GESUNDHEIT vielleicht")));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            lohnsteuerbescheinigung-2024-jonas | 2024
            steuerbescheinigung-2024-mira      | 2024
            kfz-versicherung-2026              | 2026
            spende-turnverein-2025             |
            laptop-jonas                       |
            """)
    void nimmtDasJahrAusDerUeberschrift(String name, Integer jahr) {
        assertThat(Belegregeln.jahr(merkmale(Testsatz.dokument(name)))).isEqualTo(Optional.ofNullable(jahr));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            Rechnung      | Malerbetrieb Beispiel       | HANDWERKER  | true
            Rechnung      | Sanitär Beispiel GmbH       | HANDWERKER  | true
            Rechnung      | Malerei Beispiel, Galerie   |             |
            Rechnung      | Beispiel Mitarbeitergeschenke |           |
            Bescheinigung | Kita Sonnenschein           | KINDER      | true
            Quittung      | Rosen-Apotheke              | GESUNDHEIT  | false
            Vertrag       | Malerbetrieb Beispiel       |             |
                          | Malerbetrieb Beispiel       |             |
            """)
    void urteiltNachArtUndAbsender(String art, String absender, Steuerthema thema, Boolean sicher) {
        assertThat(Belegregeln.urteile(new Merkmale(art, absender, null, "Dokument", "")))
                .isEqualTo(thema == null ? Optional.empty() : Optional.of(new Urteil(thema, sicher)));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            HANDWERKER | Summe netto 100,00 / Gesamtbetrag 119,00 EUR              | 119.00
            HANDWERKER | Rechnungsbetrag: 1.234,56 €                               | 1234.56
            HANDWERKER | Summe 10,00 / Summe 20,00                                 |
            HANDWERKER | Gesamtbetrag 119,00 / Summe 20,00                         | 119.00
            SPENDEN    | eine Geldspende in Höhe von 75,00 EUR                     | 75.00
            EINKOMMEN  | 3. Bruttoarbeitslohn 55.550,00 EUR / Summe 3,00           | 55550.00
            EINKOMMEN  | Summe 3,00                                                |
            ARBEIT     | Preis 3,00                                                |
            """)
    void liestNurEindeutigBeschrifteteBetraege(Steuerthema thema, String text, String betrag) {
        assertThat(Belegregeln.betrag(thema, text.replace(" / ", "\n")).map(Object::toString))
                .isEqualTo(Optional.ofNullable(betrag));
    }

    static Merkmale merkmale(Testdokument dokument) {
        return new Merkmale(
                dokument.art(),
                dokument.absender(),
                List.of(dokument.ordner().split("/")).get(1),
                "Dokument",
                dokument.seiten().stream().limit(2).collect(Collectors.joining("\n")));
    }
}
