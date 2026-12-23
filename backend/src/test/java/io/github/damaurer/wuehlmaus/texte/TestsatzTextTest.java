package io.github.damaurer.wuehlmaus.texte;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.testsatz.Testdokument;
import io.github.damaurer.wuehlmaus.testsatz.Testdokument.Wiedergabe;
import io.github.damaurer.wuehlmaus.testsatz.Testsatz;
import io.github.damaurer.wuehlmaus.texte.Lesung.Ergebnis;
import io.github.damaurer.wuehlmaus.texte.Lesung.Gewinnung;
import io.github.damaurer.wuehlmaus.texte.Lesung.Seite;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** Liest die gemeinsamen Testdokumente. */
class TestsatzTextTest {

    private static final Dateileser LESER = new Dateileser();
    private static final int BILDER_JE_ART = 3;

    @TempDir
    private Path ordner;

    static Stream<Testdokument> mitText() {
        return Testsatz.dokumente().stream().filter(d -> d.wiedergabe() == Wiedergabe.TEXT);
    }

    static Stream<Testdokument> bilder() {
        return Arrays.stream(Wiedergabe.values())
                .filter(art -> art != Wiedergabe.TEXT)
                .flatMap(art -> Testsatz.dokumente().stream()
                        .filter(d -> d.wiedergabe() == art)
                        .limit(BILDER_JE_ART));
    }

    @ParameterizedTest
    @MethodSource("mitText")
    void liefertGenauDenErwartetenText(Testdokument dokument) throws IOException {
        Lesung lesung = lies(dokument);

        assertThat(lesung.ergebnis()).isEqualTo(Ergebnis.GELESEN);
        assertThat(lesung.unvollstaendig()).isFalse();
        assertThat(lesung.seiten()).extracting(Seite::gewinnung).containsOnly(Gewinnung.TEXTEBENE);
        assertThat(lesung.seiten())
                .extracting(seite -> woerter(seite.text()))
                .isEqualTo(dokument.seiten().stream()
                        .map(TestsatzTextTest::woerter)
                        .toList());
    }

    @ParameterizedTest
    @MethodSource("bilder")
    void scansUndFotosWartenAufDieTexterkennung(Testdokument dokument) throws IOException {
        Lesung lesung = lies(dokument);

        assertThat(lesung.ergebnis()).isEqualTo(Ergebnis.GELESEN);
        assertThat(lesung.seiten()).hasSameSizeAs(dokument.seiten()).containsOnly(Seite.BILD);
    }

    private Lesung lies(Testdokument dokument) throws IOException {
        return LESER.lies(Testsatz.schreibe(dokument, ordner), dokument.dateiname());
    }

    /** Wo umbrochen wird und wie breit Lücken sind, darf abweichen. */
    private static List<String> woerter(String text) {
        return List.of(text.strip().split("\\s+"));
    }
}
