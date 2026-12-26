package io.github.damaurer.wuehlmaus.texte;

import io.github.damaurer.wuehlmaus.ablage.AblageNichtErreichbar;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Originale;
import io.github.damaurer.wuehlmaus.dokumente.Originale.Original;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Arbeitet mit der Datei eines Dokuments, während jemand auf das Ergebnis wartet. */
@Component
class Sofortarbeit {

    @FunctionalInterface
    interface Arbeit<T> {

        T erledige(Path kopie, Original original) throws IOException, InterruptedException;
    }

    /** Jede braucht einen Leseprozess mit eigenem Speicher. Weitere Anfragen warten so lange. */
    private static final int GLEICHZEITIG = 2;

    private static final int SEKUNDEN_WARTEN = 60;

    private final Originale originale;
    private final Arbeitskopien arbeitskopien;
    private final Semaphore plaetze = new Semaphore(GLEICHZEITIG, true);

    Sofortarbeit(Originale originale, Arbeitskopien arbeitskopien) {
        this.originale = originale;
        this.arbeitskopien = arbeitskopien;
    }

    /** @param abgebrochen was die Person liest, wenn der Leseprozess dabei endet */
    <T> T mit(UUID dokument, Text abgebrochen, Arbeit<T> arbeit) throws IOException, InterruptedException {
        if (!plaetze.tryAcquire(SEKUNDEN_WARTEN, TimeUnit.SECONDS)) {
            throw gehtNicht(Text.von("dokument.fehler.vielZuTun"));
        }
        try {
            return mitErsterDatei(dokument, arbeit);
        } catch (Leseprozesse.Abgebrochen e) {
            throw gehtNicht(abgebrochen);
        } catch (AblageNichtErreichbar e) {
            throw gehtNicht(Text.von("dokument.fehler.ordnerNichtErreichbar"));
        } finally {
            plaetze.release();
        }
    }

    private <T> T mitErsterDatei(UUID dokument, Arbeit<T> arbeit) throws IOException, InterruptedException {
        for (Original original : originale.zu(dokument)) {
            Path kopie = Files.createTempFile("wuehlmaus-ansicht", null);
            try {
                arbeitskopien.hole(original, kopie);
                return arbeit.erledige(kopie, original);
            } catch (NoSuchFileException e) {
                // Vielleicht liegt derselbe Inhalt noch woanders.
            } finally {
                Files.deleteIfExists(kopie);
            }
        }
        throw gehtNicht(Text.von("dokument.fehler.dateiVerschwunden"));
    }

    static Abgelehnt gehtNicht(Text text) {
        return new Abgelehnt(HttpStatus.SERVICE_UNAVAILABLE, text);
    }
}
