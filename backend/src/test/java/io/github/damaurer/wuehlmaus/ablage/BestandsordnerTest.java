package io.github.damaurer.wuehlmaus.ablage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.damaurer.wuehlmaus.api.Deutsch;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BestandsordnerTest {

    private static final Ablagepfad BRIEF = new Ablagepfad("Brief.txt");

    @TempDir
    private Path ordner;

    @Test
    void ohneEinstellungGibtEsKeinen() {
        Bestandsordner bestand = new Bestandsordner("");

        assertThat(bestand.quelle()).isEmpty();
        assertThat(bestand.sucheProblem()).isEmpty();
    }

    @Test
    void einLeererOrdnerGiltAlsNichtErreichbar() throws IOException {
        Bestandsordner bestand = new Bestandsordner(ordner.toString());
        Dateiquelle quelle = bestand.quelle().orElseThrow();

        assertThat(bestand.sucheProblem())
                .hasValueSatisfying(text -> assertThat(Deutsch.von(text)).contains("leer oder nicht eingehängt"));
        assertThatThrownBy(() -> quelle.angaben(BRIEF)).isInstanceOf(AblageNichtErreichbar.class);

        Files.writeString(ordner.resolve("anderer.txt"), "x");
        assertThat(bestand.sucheProblem()).isEmpty();
        assertThatThrownBy(() -> quelle.angaben(BRIEF)).isInstanceOf(NoSuchFileException.class);
    }

    @Test
    void einFehlenderOrdnerIstEinProblem() {
        assertThat(new Bestandsordner(ordner.resolve("fehlt").toString()).sucheProblem())
                .hasValueSatisfying(text -> assertThat(Deutsch.von(text)).contains("oder er fehlt"));
    }

    @Test
    void einzelneAngabenStimmenMitDemAuflistenUeberein() throws IOException {
        Files.writeString(ordner.resolve("Brief.txt"), "Inhalt");
        Dateiquelle quelle = new Bestandsordner(ordner.toString()).quelle().orElseThrow();

        try (var inhalt = quelle.listeAuf(Ablagepfad.WURZEL)) {
            assertThat(inhalt.toList()).containsExactly(quelle.angaben(BRIEF));
        }
    }
}
