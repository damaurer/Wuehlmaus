package io.github.damaurer.wuehlmaus.ablage;

import java.io.IOException;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.io.TempDir;

/** Der Testsatz so, als könnte das Dateisystem keine Hardlinks, wie exFAT oder manche Freigabe. */
class OhneVerweiseTest extends AblageTestsatz {

    @TempDir
    private Path wurzel;

    @Override
    protected Ablage leereAblage() throws IOException {
        UUID kennung = UUID.randomUUID();
        OrdnerAblage.schreibeKennzeichen(wurzel, kennung);
        return new OrdnerAblage(wurzel, kennung, false);
    }
}
