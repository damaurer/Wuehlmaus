package io.github.damaurer.wuehlmaus.einlesen;

import io.github.damaurer.wuehlmaus.ablage.Quellenordner;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Dokumentaufnahme;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Quellenart;
import io.github.damaurer.wuehlmaus.einlesen.Quellenverzeichnis.Ordner;
import io.github.damaurer.wuehlmaus.einlesen.Quellenverzeichnis.QuelleGeaendert;
import io.github.damaurer.wuehlmaus.personen.Konten;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Sorgt dafür, dass jeder eingeschaltete eingehängte Ordner genau einen {@link Ordnerwaechter} hat. Ordner unter dem
 * Eingang übernimmt die {@link Eingangsueberwachung}.
 */
@Component
public class Ordnerueberwachung implements SmartLifecycle {

    private static final Logger LOG = LoggerFactory.getLogger(Ordnerueberwachung.class);

    private final Ordnerwaechter.Umgebung umgebung;
    private final Map<UUID, Ordnerwaechter> waechter = new ConcurrentHashMap<>();
    private final Semaphore geaendert = new Semaphore(0);

    private volatile @Nullable Thread thread;

    Ordnerueberwachung(
            Quellenordner quellen,
            Quellenverzeichnis verzeichnis,
            Funde funde,
            Dokumentaufnahme aufnahme,
            Konten konten,
            @Value("${wuehlmaus.bestand.takt}") Duration takt,
            @Value("${wuehlmaus.bestand.durchsicht}") Duration abstand) {
        this.umgebung = new Ordnerwaechter.Umgebung(quellen, verzeichnis, funde, aufnahme, konten, takt, abstand);
    }

    /** Ob sich Ordner nicht oder nicht ganz lesen lassen. Antwortet sofort, welche es sind, steht unter „Quellen“. */
    public Optional<Text> hinweis() {
        long gestoert = waechter.values().stream()
                .filter(einer -> einer.problem().isPresent())
                .count();
        return gestoert == 0 ? Optional.empty() : Optional.of(Text.von("quellen.hinweis", "anzahl", gestoert));
    }

    Optional<Text> problem(UUID quelle) {
        return Optional.ofNullable(waechter.get(quelle)).flatMap(Ordnerwaechter::problem);
    }

    @TransactionalEventListener
    void siehGleichNach(QuelleGeaendert ereignis) {
        geaendert.release();
    }

    @Override
    public synchronized void start() {
        if (thread == null) {
            thread = Thread.ofPlatform().daemon().name("quellen").unstarted(this::laufe);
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
        try {
            while (thread == Thread.currentThread()) {
                try {
                    gleicheAb(Zugriff.alsDienst(() -> umgebung.verzeichnis().ordner(Quellenart.ORDNER)));
                } catch (RuntimeException e) {
                    // Meist ist die Datenbank kurz weg.
                    LOG.error("Die überwachten Ordner ließen sich nicht abfragen", e);
                }
                geaendert.tryAcquire(umgebung.takt().toMillis(), TimeUnit.MILLISECONDS);
                geaendert.drainPermits();
            }
        } catch (InterruptedException e) {
            // Die Anwendung endet.
        } finally {
            gleicheAb(List.of());
        }
    }

    private void gleicheAb(List<Ordner> alle) {
        Set<UUID> aktive = alle.stream().filter(Ordner::aktiv).map(Ordner::id).collect(Collectors.toSet());
        waechter.entrySet().removeIf(eintrag -> {
            if (aktive.contains(eintrag.getKey())) {
                return false;
            }
            eintrag.getValue().beende();
            return true;
        });
        for (Ordner ordner : alle) {
            if (ordner.aktiv()) {
                waechter.computeIfAbsent(ordner.id(), id -> {
                    Ordnerwaechter neu = new Ordnerwaechter(umgebung, id, ordner.pfad());
                    neu.beginne();
                    return neu;
                });
            }
        }
    }
}
