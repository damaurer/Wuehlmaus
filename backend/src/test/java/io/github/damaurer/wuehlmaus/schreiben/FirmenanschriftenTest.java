package io.github.damaurer.wuehlmaus.schreiben;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class FirmenanschriftenTest {

    private static final String ABSENDER = "Stadtwerke Musterstadt";

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Stadtwerke Musterstadt GmbH · Energieweg 1 · 12345 Musterstadt\n\nMira Beispiel\nAhornweg 7\n54321 Ahausen",
                "Stadtwerke Musterstadt GmbH\nEnergieweg 1\n12345 Musterstadt\nTelefon 0123 456",
                "Stadtwerke Musterstadt GmbH\nKundenservice\nEnergieweg 1\n12345 Musterstadt",
                "Vertrag zwischen Mira Beispiel, Ahornweg 7, 54321 Ahausen und der Stadtwerke\nMusterstadt GmbH, Energieweg 1, 12345 Musterstadt.",
                "Stadtwerke Musterstadt GmbH Energieweg 1, D-12345 Musterstadt Tel. 0123",
                "STADTWERKE MUSTERSTADT | Energieweg 1 | 12345 Musterstadt | www.example.org"
            })
    void findetDieAnschriftHinterDemNamen(String text) {
        var stelle = Firmenanschriften.in(text, ABSENDER).orElseThrow();
        assertThat(stelle.anschrift()).isEqualTo("Energieweg 1\n12345 Musterstadt");
        assertThat(text.substring(stelle.anfang(), stelle.ende()))
                .startsWith("Energieweg 1")
                .endsWith("12345 Musterstadt");
    }

    @Test
    void kenntPostfaecherUndLangeOrtsnamen() {
        assertThat(Firmenanschriften.in("Hamsterbank AG\nPostfach 12 34\n60311 Frankfurt am Main", "Hamsterbank"))
                .hasValueSatisfying(
                        stelle -> assertThat(stelle.anschrift()).isEqualTo("Postfach 12 34\n60311 Frankfurt am Main"));
    }

    /** Die eigene Anschrift steht fast immer unter dem Briefkopf. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "Stadtwerke Musterstadt GmbH\n\nMira Beispiel\nAhornweg 7\n54321 Ahausen",
                "Stadtwerke Musterstadt GmbH\nRechnung für Mira Beispiel, Ahornweg 7, 54321 Ahausen",
                "Andere Werke GmbH\nEnergieweg 1\n12345 Musterstadt",
                "Stadtwerke Musterstadt, Kundennummer 12345"
            })
    void nimmtNieEineFremde(String text) {
        assertThat(Firmenanschriften.in(text, ABSENDER)).isEmpty();
    }

    @Test
    void rechnetAuchBeiLangenTextenNichtEwig() {
        String lang = "A".repeat(20_000) + " " + "Am Weg 1 ".repeat(5_000) + "12345 ".repeat(5_000);
        Assertions.assertTimeoutPreemptively(
                Duration.ofSeconds(10),
                () -> assertThat(Firmenanschriften.in(lang, ABSENDER)).isEmpty());
    }
}
