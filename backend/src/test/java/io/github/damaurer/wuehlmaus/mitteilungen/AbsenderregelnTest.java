package io.github.damaurer.wuehlmaus.mitteilungen;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.mitteilungen.Absenderregeln.Brief;
import io.github.damaurer.wuehlmaus.mitteilungen.Absenderregeln.Urteil;
import io.github.damaurer.wuehlmaus.mitteilungen.Mitteilungen.Grundart;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class AbsenderregelnTest {

    private static final LocalDate HEUTE = LocalDate.of(2026, 12, 27);

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    Finanzamt Musterhausen                      | BEHOERDE
                    Hauptzollamt Beispielhafen                  | BEHOERDE
                    Stadt Musterhausen, Bürgerbüro              | BEHOERDE
                    Landkreis Musterland, Bußgeldstelle         | BEHOERDE
                    Rentenversicherung Musterland               | BEHOERDE
                    Familienkasse Musterland                    | BEHOERDE
                    Krankenkasse Wohlauf                        | VERSICHERUNG
                    Dachsbau Versicherung AG                    | VERSICHERUNG
                    Hamsterbank eG                              | BANK
                    Sparkasse Musterhausen                      | BANK
                    """)
    void erkenntAmNamenWerEsIst(String name, Grundart art) {
        assertThat(Absenderregeln.beurteile(name, List.of(brief("Brief", 12)), HEUTE))
                .contains(new Urteil(art, true));
        assertThat(Absenderregeln.beurteile(name, List.of(brief("Brief", 80)), HEUTE))
                .contains(new Urteil(art, false));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Stadtwerke Musterhausen GmbH", "Bankett Musterhausen", "Stadtmarketing Musterhausen"})
    void aehnlicheNamenSindKeineBehoerdeUndKeineBank(String name) {
        assertThat(Absenderregeln.beurteile(name, List.of(brief("Rechnung", 1)), HEUTE))
                .isEmpty();
    }

    @Test
    void werLaufendLohnAbrechnetIstDerArbeitgeber() {
        assertThat(Absenderregeln.beurteile("Grabowerk", List.of(brief("Lohnabrechnung", 1)), HEUTE))
                .contains(new Urteil(Grundart.ARBEITGEBER, true));
        assertThat(Absenderregeln.beurteile("Grabowerk", List.of(brief("Lohnabrechnung", 9)), HEUTE))
                .contains(new Urteil(Grundart.ARBEITGEBER, false));
    }

    @Test
    void werOefterSchreibtIstNurEineVermutung() {
        Brief einer = brief("Rechnung", 2);
        assertThat(Absenderregeln.beurteile("Praxis Dr. Heil", List.of(einer), HEUTE))
                .isEmpty();
        assertThat(Absenderregeln.beurteile("Praxis Dr. Heil", List.of(einer, brief(null, 8)), HEUTE))
                .contains(new Urteil(Grundart.KONTAKT, false));
        assertThat(Absenderregeln.beurteile("Frischemarkt", List.of(brief("Quittung", 1), brief("Quittung", 2)), HEUTE))
                .isEmpty();
    }

    private static Brief brief(@Nullable String art, int monate) {
        return new Brief(art, HEUTE.minusMonths(monate));
    }
}
