package io.github.damaurer.wuehlmaus.ablage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * Der Testsatz gegen eine eingehängte Netzwerkfreigabe. {@code deploy/pruefung/netzwerkfreigabe.sh}
 * stellt sie bereit.
 */
@EnabledIfEnvironmentVariable(named = "WUEHLMAUS_TEST_FREIGABE", matches = ".+")
class NetzwerkfreigabeTest extends AblageTestsatz {

    @Override
    protected Ablage leereAblage() throws IOException {
        Path wurzel = Files.createTempDirectory(Path.of(System.getenv("WUEHLMAUS_TEST_FREIGABE")), "test");
        UUID kennung = UUID.randomUUID();
        OrdnerAblage.schreibeKennzeichen(wurzel, kennung);
        return new OrdnerAblage(wurzel, kennung);
    }
}
