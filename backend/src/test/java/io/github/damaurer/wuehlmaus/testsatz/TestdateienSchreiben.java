package io.github.damaurer.wuehlmaus.testsatz;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/** Schreibt alle Testdokumente als Dateien, zum Ansehen und Ausprobieren. Läuft nur, wenn man ihn mit {@code -Dtest} nennt. */
@EnabledIfSystemProperty(named = "test", matches = "TestdateienSchreiben")
class TestdateienSchreiben {

    @Test
    void schreibt() {
        Path ordner = Path.of("target", "testsatz", "dateien");
        Testsatz.dokumente().parallelStream().forEach(dokument -> {
            try {
                Testsatz.schreibe(dokument, ordner);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
        System.out.println("Die Dateien liegen unter " + ordner.toAbsolutePath());
    }
}
