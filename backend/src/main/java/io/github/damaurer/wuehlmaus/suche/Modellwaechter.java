package io.github.damaurer.wuehlmaus.suche;

import io.github.damaurer.wuehlmaus.auftraege.Chatvorrang;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.modelle.EingebautesModell;
import java.time.Duration;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Sieht regelmäßig nach dem eingebauten Modell und setzt den Suchindex fort, sobald es da ist oder ein
 * anderes geworden ist.
 */
@Component
class Modellwaechter implements SmartLifecycle {

    private static final Logger LOG = LoggerFactory.getLogger(Modellwaechter.class);

    private final EingebautesModell modell;
    private final Suchindex suchindex;
    private final Chatvorrang vorrang;
    private final Duration pause;

    private volatile @Nullable Thread thread;

    Modellwaechter(
            EingebautesModell modell,
            Suchindex suchindex,
            Chatvorrang vorrang,
            @Value("${wuehlmaus.eingebautes-modell.nachsehen}") Duration pause) {
        this.modell = modell;
        this.suchindex = suchindex;
        this.vorrang = vorrang;
        this.pause = pause;
    }

    @Override
    public synchronized void start() {
        if (thread == null && modell.eingestellt()) {
            thread = Thread.ofVirtual().name("eingebautes-modell").unstarted(this::laufe);
            thread.start();
        }
    }

    @Override
    public synchronized void stop() {
        if (thread != null) {
            thread.interrupt();
            thread = null;
        }
    }

    @Override
    public boolean isRunning() {
        return thread != null;
    }

    private void laufe() {
        while (thread == Thread.currentThread()) {
            try {
                // Selbst die kurze Probe bremst eine Antwort, die das LLM auf demselben Gerät schreibt.
                boolean spaeter = vorrang.gilt() && modell.name().isPresent();
                if (!spaeter && modell.pruefe()) {
                    Zugriff.alsDienst(() -> {
                        suchindex.stosseAn();
                        return null;
                    });
                }
            } catch (RuntimeException e) {
                // Meist ist die Datenbank kurz weg.
                LOG.error("Der Suchindex ließ sich nicht prüfen", e);
            }
            try {
                Thread.sleep(pause);
            } catch (InterruptedException e) {
                return;
            }
        }
    }
}
