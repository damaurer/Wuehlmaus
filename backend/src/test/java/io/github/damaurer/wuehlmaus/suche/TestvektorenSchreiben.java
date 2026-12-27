package io.github.damaurer.wuehlmaus.suche;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.modelle.EingebautesModell;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/** Zeichnet die {@link Testvektoren} neu auf, siehe docs/entwicklung.md. Braucht das echte Modell. */
@SpringBootTest(properties = "wuehlmaus.eingebautes-modell.adresse=${WUEHLMAUS_TEST_EINGEBAUTES_MODELL}")
@EnabledIfEnvironmentVariable(named = "WUEHLMAUS_TEST_EINGEBAUTES_MODELL", matches = ".+")
@Import(Datenbankcontainer.class)
class TestvektorenSchreiben {

    @Autowired
    private EingebautesModell modell;

    @Test
    void schreibt() throws IOException {
        assertThat(modell.pruefe()).as("Das eingebaute Modell antwortet").isTrue();
        Path datei = Path.of("src", "test", "resources").resolve(Testvektoren.DATEI);
        try (OutputStream ausgabe = Files.newOutputStream(datei)) {
            for (String text : Testvektoren.texte()) {
                ausgabe.write(Testvektoren.zeile(text, modell.berechne(text).werte()));
            }
        }
    }
}
