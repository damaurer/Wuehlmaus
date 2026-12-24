package io.github.damaurer.wuehlmaus;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

class ModulgrenzenTest {

    private final ApplicationModules module = ApplicationModules.of(WuehlmausAnwendung.class);

    @Test
    void keinModulGreiftInDasInnereEinesAnderen() {
        module.verify();
    }

    @Test
    void dieErstenFachmoduleSindErkannt() {
        assertThat(module.stream().map(modul -> modul.getIdentifier().toString()))
                .contains(
                        "personen",
                        "zugaenge",
                        "modelle",
                        "auftraege",
                        "ablage",
                        "betrieb",
                        "dokumente",
                        "einlesen",
                        "einordnung",
                        "fakten",
                        "neuigkeiten",
                        "suche",
                        "texte");
    }
}
