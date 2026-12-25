package io.github.damaurer.wuehlmaus.einlesen;

import io.github.damaurer.wuehlmaus.ablage.AblageNichtErreichbar;
import io.github.damaurer.wuehlmaus.ablage.Dateiquelle;
import io.github.damaurer.wuehlmaus.dokumente.Dokumentaufnahme;
import io.github.damaurer.wuehlmaus.dokumente.Dokumentaufnahme.BekannteDatei;
import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.util.List;
import java.util.UUID;

/** Die Gegenrichtung zum {@link Rundgang}: ob alles Bekannte noch da ist. */
final class Abgleich {

    private static final UUID ANFANG = new UUID(0, 0);

    private Abgleich() {}

    static boolean kenntDateien(Dokumentaufnahme aufnahme, UUID quelleId) {
        return !aufnahme.vorhandene(quelleId, ANFANG, 1).isEmpty();
    }

    static void sucheVermisste(Dokumentaufnahme aufnahme, Dateiquelle quelle, UUID quelleId)
            throws AblageNichtErreichbar, InterruptedException {
        UUID letzte = ANFANG;
        List<BekannteDatei> bekannte = aufnahme.vorhandene(quelleId, letzte, Rundgang.SCHUB);
        while (!bekannte.isEmpty()) {
            for (BekannteDatei datei : bekannte) {
                if (Thread.interrupted()) {
                    throw new InterruptedException();
                }
                try {
                    quelle.angaben(datei.pfad());
                } catch (AblageNichtErreichbar e) {
                    throw e;
                } catch (NoSuchFileException e) {
                    aufnahme.vermisse(datei.id());
                } catch (IOException e) {
                    // Nicht lesbar heißt nicht, dass sie fehlt.
                }
            }
            letzte = bekannte.getLast().id();
            bekannte = aufnahme.vorhandene(quelleId, letzte, Rundgang.SCHUB);
        }
    }
}
