package io.github.damaurer.wuehlmaus.fakten;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.einordnung.Haushalt;
import io.github.damaurer.wuehlmaus.einordnung.Haushalt.Person;
import io.github.damaurer.wuehlmaus.fakten.Fakt.Zugehoerigkeit;
import io.github.damaurer.wuehlmaus.fakten.Pruefung.Ergebnis;
import io.github.damaurer.wuehlmaus.testsatz.Testdokument;
import io.github.damaurer.wuehlmaus.testsatz.Testsatz;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PersonenangabenTest {

    private static final LocalDate HEUTE = LocalDate.of(2026, 12, 26);
    private static final Person JONAS = new Person(UUID.randomUUID(), "Jonas Beispiel");
    private static final Person MIRA = new Person(UUID.randomUUID(), "Mira Beispiel");
    private static final Haushalt HAUSHALT = new Haushalt(List.of(JONAS, MIRA));

    @Test
    void findetImTestsatzNurDieEigeneAnschriftUndDieRichtigenGeburtstage() {
        int anschriften = 0;
        int geburtstage = 0;
        for (Testdokument dokument : Testsatz.dokumente()) {
            List<Seite> seiten = new ArrayList<>();
            dokument.seiten().forEach(text -> seiten.add(new Seite(seiten.size() + 1, text)));
            Ergebnis ergebnis = Personenangaben.in(seiten, HAUSHALT, HEUTE);
            for (Fakt fakt : ergebnis.fakten()) {
                assertThat(seiten.get(fakt.seite() - 1).text().substring(fakt.anfang(), fakt.ende()))
                        .isEqualTo(fakt.wert());
                Zugehoerigkeit wem = ergebnis.zugehoerigkeit().get(fakt);
                if (fakt.art() == Faktart.ANSCHRIFT) {
                    anschriften++;
                    assertThat(fakt.vergleichswert()).as(fakt.wert()).isEqualTo("AHORNWEG700815MUSTERHAUSEN");
                } else {
                    geburtstage++;
                    assertThat(fakt.vergleichswert())
                            .isEqualTo(JONAS.id().equals(wem.person()) ? "1986-03-14" : "1988-09-23");
                }
            }
        }
        assertThat(anschriften).isGreaterThan(50);
        assertThat(geburtstage).isGreaterThanOrEqualTo(4);
    }

    @Test
    void werAlleinDastehtDemGehoertSie() {
        Ergebnis einer = in(
                "Absender AG\nWerkstr. 1\n12345 Fabrikstadt\n\nFrau\nMira Beispiel\n  Am Markt 3-5 b \nD-12345 Neustadt (Dosse)\n");
        assertThat(einer.fakten()).extracting(Fakt::wert).containsExactly("Am Markt 3-5 b \nD-12345 Neustadt (Dosse)");
        assertThat(einer.zugehoerigkeit().values()).containsExactly(new Zugehoerigkeit(false, MIRA.id()));

        for (String namen : List.of("Jonas und Mira Beispiel", "Jonas Beispiel\nMira Beispiel")) {
            Ergebnis beide = in(namen + "\nAhornweg 7\n12345 Musterstadt");
            assertThat(beide.fakten()).hasSize(1);
            assertThat(beide.zugehoerigkeit()).as("gilt für die Besitzer").isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                // Steht nur ein Teil des Namens da, ist es vielleicht eine Firma oder ein Kind.
                "Beispiel GmbH\nAhornweg 7\n12345 Musterstadt",
                "Lina Beispiel\nAhornweg 7\n12345 Musterstadt",
                "Jonas Beispiel    Personalnummer 7\nAhornweg 7    Klasse 3\n12345 Musterstadt    x",
                "Jonas Beispiel\nRechnung 7\n12345,00 EUR",
                "Lina Beispiel, geboren am 17.06.2014",
                "Mira Beispiel für ihr Kind Lina, geboren am 17.06.2014",
                "Jonas Beispiel\nLina Beispiel\ngeb. am 17.06.2014",
                "Jonas und Mira Beispiel, geb. 17.06.1984",
                "Jonas Beispiel, geboren am 14.03.2086",
                "Mira Beispiel, geborene Muster"
            })
    void imZweifelNichts(String text) {
        assertThat(in(text).fakten()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Jonas Beispiel, geboren am 14.03.1986",
                "| Jonas Beispiel | geboren am 14. März 1986",
                "Versicherter: Jonas Beispiel (geb. 14.03.1986)",
                "Jonas Beispiel\nGeburtsdatum: 14.03.1986"
            })
    void geburtsdatum(String text) {
        assertThat(in(text).fakten()).extracting(Fakt::vergleichswert).containsExactly("1986-03-14");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Musterstraße 5, 12345 Musterstadt",
                "Musterstr. 5\n12345 Musterstadt",
                "MUSTERSTRASSE 5 / D-12345 Musterstadt",
                "Muster-Str 5, D - 12345 Musterstadt"
            })
    void eineAnschriftInVielenSchreibweisen(String anschrift) {
        assertThat(Werte.anschrift(anschrift)).isEqualTo("MUSTERSTR512345MUSTERSTADT");
    }

    private static Ergebnis in(String text) {
        return Personenangaben.in(List.of(new Seite(1, text)), HAUSHALT, HEUTE);
    }
}
