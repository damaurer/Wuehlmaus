package io.github.damaurer.wuehlmaus.einlesen;

import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import io.github.damaurer.wuehlmaus.ablage.Dateiquelle;
import java.io.Closeable;
import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Sammelt, in welchen Ordnern sich laut Dateisystem etwas geändert hat, bis jemand danach fragt. */
final class Ordnermeldungen {

    private static final Logger LOG = LoggerFactory.getLogger(Ordnermeldungen.class);

    private static final int EINZELN_HOECHSTENS = 50;

    private final Set<Ablagepfad> gemeldet = new HashSet<>();
    private @Nullable Closeable beobachtung;

    /** Läuft sie schon, geschieht nichts. */
    void beobachte(Dateiquelle quelle) {
        if (beobachtung == null) {
            try {
                beobachtung = quelle.beobachte(this::melde).orElse(() -> {});
            } catch (IOException e) {
                LOG.warn("Ein Ordner lässt sich nicht beobachten, er wird nur regelmäßig durchgesehen", e);
                beobachtung = () -> {};
            }
        }
    }

    void beende() {
        if (beobachtung != null) {
            try {
                beobachtung.close();
            } catch (IOException e) {
                LOG.debug("Die Beobachtung ließ sich nicht beenden");
            }
            beobachtung = null;
        }
    }

    /** Danach ist die Sammlung leer. Kam sehr viel, steht nur {@link Ablagepfad#WURZEL} darin. */
    List<Ablagepfad> hole() {
        synchronized (gemeldet) {
            List<Ablagepfad> alle =
                    gemeldet.contains(Ablagepfad.WURZEL) ? List.of(Ablagepfad.WURZEL) : List.copyOf(gemeldet);
            gemeldet.clear();
            return alle;
        }
    }

    private void melde(Ablagepfad ordner) {
        synchronized (gemeldet) {
            if (gemeldet.size() < EINZELN_HOECHSTENS) {
                gemeldet.add(ordner);
            } else {
                gemeldet.clear();
                gemeldet.add(Ablagepfad.WURZEL);
            }
        }
    }
}
