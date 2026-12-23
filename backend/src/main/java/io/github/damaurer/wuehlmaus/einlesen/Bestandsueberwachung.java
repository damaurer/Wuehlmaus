package io.github.damaurer.wuehlmaus.einlesen;

import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import io.github.damaurer.wuehlmaus.ablage.Bestandsordner;
import io.github.damaurer.wuehlmaus.ablage.Dateiquelle;
import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import java.io.Closeable;
import java.io.IOException;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Veranlasst, dass der Bestandsordner durchgesehen wird: alle paar Minuten ganz und nach einer Meldung
 * des Dateisystems gleich dort, wo sich etwas geändert hat. Netzwerkfreigaben melden nicht verlässlich.
 *
 * <p>Läuft in einem eigenen Thread, denn eine Freigabe ohne Gegenstelle kann jeden Zugriff anhalten.
 */
@Component
public class Bestandsueberwachung implements SmartLifecycle {

    private static final Logger LOG = LoggerFactory.getLogger(Bestandsueberwachung.class);

    private static final Duration GEDULD = Duration.ofSeconds(10);
    private static final int EINZELN_HOECHSTENS = 50;

    private final Bestandsordner bestand;
    private final Durchsicht durchsicht;
    private final Auftraege auftraege;
    private final Duration takt;
    private final Duration abstand;

    private final Set<Ablagepfad> gemeldet = new HashSet<>();
    private @Nullable Closeable beobachtung;
    private @Nullable Long letzteDurchsicht;

    private volatile @Nullable String problem;
    private volatile long pruefungSeit;
    private volatile boolean prueftGerade;
    private volatile @Nullable Thread thread;

    Bestandsueberwachung(
            Bestandsordner bestand,
            Durchsicht durchsicht,
            Auftraege auftraege,
            @Value("${wuehlmaus.bestand.takt}") Duration takt,
            @Value("${wuehlmaus.bestand.durchsicht}") Duration abstand) {
        this.bestand = bestand;
        this.durchsicht = durchsicht;
        this.auftraege = auftraege;
        this.takt = takt;
        this.abstand = abstand;
    }

    /** Warum vorhandene Dokumente nicht oder nicht alle eingelesen werden. Antwortet sofort. */
    public Optional<String> hinweis() {
        if (prueftGerade && System.nanoTime() - pruefungSeit > GEDULD.toNanos()) {
            return Optional.of("Der Ordner mit den vorhandenen Dokumenten antwortet nicht. Sie werden deshalb gerade"
                    + " nicht eingelesen. Prüfe, ob das Gerät mit den Dateien eingeschaltet und im Heimnetz ist.");
        }
        if (problem != null) {
            return Optional.of(problem);
        }
        int ordner = durchsicht.nichtLesbar();
        return ordner == 0
                ? Optional.empty()
                : Optional.of(("Unterordner mit vorhandenen Dokumenten, die sich nicht lesen lassen: %d. Alles andere"
                                + " wird eingelesen. Gib der Wühlmaus Leserechte, wie es die Anleitung beschreibt.")
                        .formatted(ordner));
    }

    @Override
    public synchronized void start() {
        if (thread == null && bestand.quelle().isPresent()) {
            thread = Thread.ofPlatform().daemon().name("bestand").unstarted(this::laufe);
            thread.start();
        }
    }

    /** Wartet nicht: Hängt der Zugriff auf die Freigabe, lässt er sich auch nicht unterbrechen. */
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
                    sieNach();
                } catch (RuntimeException e) {
                    // Meist ist die Datenbank kurz weg.
                    LOG.error("Der Bestandsordner ließ sich nicht prüfen", e);
                }
                Thread.sleep(takt);
            }
        } catch (InterruptedException e) {
            // Die Anwendung endet.
        } finally {
            beendeBeobachtung();
        }
    }

    private void sieNach() {
        pruefungSeit = System.nanoTime();
        prueftGerade = true;
        try {
            String neu = bestand.sucheProblem().orElse(null);
            if (neu != null && problem == null) {
                LOG.warn("Der Bestandsordner ist nicht zu lesen, Näheres steht unter „Einstellungen“");
            }
            problem = neu;
        } finally {
            prueftGerade = false;
        }
        if (problem != null) {
            // Danach ist womöglich etwas anderes eingehängt, von dem die alte Beobachtung nichts erfährt.
            beendeBeobachtung();
            letzteDurchsicht = null;
            return;
        }
        beobachte(bestand.quelle().orElseThrow());
        Zugriff.alsDienst(() -> {
            veranlasse();
            return null;
        });
    }

    private void veranlasse() {
        boolean faellig = letzteDurchsicht == null || System.nanoTime() - letzteDurchsicht > abstand.toNanos();
        // Dauert eine Durchsicht länger als der Abstand, stauen sich keine weiteren an.
        if (faellig && !auftraege.offen(Durchsicht.NAME)) {
            holeGemeldete();
            auftraege.stelleEin(Durchsicht.fuer(Ablagepfad.WURZEL));
            letzteDurchsicht = System.nanoTime();
            return;
        }
        holeGemeldete().forEach(ordner -> auftraege.stelleEin(Durchsicht.fuer(ordner)));
    }

    private void beobachte(Dateiquelle quelle) {
        if (beobachtung == null) {
            try {
                beobachtung = quelle.beobachte(this::melde).orElse(() -> {});
            } catch (IOException e) {
                LOG.warn("Der Bestandsordner lässt sich nicht beobachten, er wird nur regelmäßig durchgesehen", e);
                beobachtung = () -> {};
            }
        }
    }

    private void beendeBeobachtung() {
        if (beobachtung != null) {
            try {
                beobachtung.close();
            } catch (IOException e) {
                LOG.debug("Die Beobachtung ließ sich nicht beenden");
            }
            beobachtung = null;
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

    private List<Ablagepfad> holeGemeldete() {
        synchronized (gemeldet) {
            List<Ablagepfad> alle =
                    gemeldet.contains(Ablagepfad.WURZEL) ? List.of(Ablagepfad.WURZEL) : List.copyOf(gemeldet);
            gemeldet.clear();
            return alle;
        }
    }
}
