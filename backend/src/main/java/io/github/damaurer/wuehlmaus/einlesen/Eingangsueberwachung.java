package io.github.damaurer.wuehlmaus.einlesen;

import io.github.damaurer.wuehlmaus.ablage.Ablage;
import io.github.damaurer.wuehlmaus.ablage.AblageNichtErreichbar;
import io.github.damaurer.wuehlmaus.ablage.Dateiablage;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Dokumentaufnahme;
import io.github.damaurer.wuehlmaus.dokumente.Ordnerschema;
import io.github.damaurer.wuehlmaus.personen.Konten;
import java.io.IOException;
import java.time.Duration;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Sieht alle paar Sekunden nach, ob im Eingang der eigenen Ablage etwas Neues liegt.
 *
 * <p>Meldungen des Dateisystems braucht es dafür nicht: Der Eingang ist fast immer leer, und auf
 * Netzwerkfreigaben fehlen sie ohnehin. Ein eigener Thread, denn eine Freigabe ohne Gegenstelle kann jeden
 * Zugriff anhalten.
 */
@Component
public class Eingangsueberwachung implements SmartLifecycle {

    private static final Logger LOG = LoggerFactory.getLogger(Eingangsueberwachung.class);

    /** Liegt sehr viel darin, bleibt neben dem Nachsehen genug Zeit für das Aufnehmen. */
    private static final int PAUSE_JE_DAUER = 5;

    private final Dateiablage dateiablage;
    private final Funde funde;
    private final Dokumentaufnahme aufnahme;
    private final Konten konten;
    private final Duration takt;

    private volatile @Nullable Text problem;
    private volatile @Nullable Thread thread;

    Eingangsueberwachung(
            Dateiablage dateiablage,
            Funde funde,
            Dokumentaufnahme aufnahme,
            Konten konten,
            @Value("${wuehlmaus.eingang.takt}") Duration takt) {
        this.dateiablage = dateiablage;
        this.funde = funde;
        this.aufnahme = aufnahme;
        this.konten = konten;
        this.takt = takt;
    }

    /** Warum aus dem Eingang nicht alles eingelesen wird. Fehlt die ganze Ablage, sagt das {@link Dateiablage}. */
    public Optional<Text> hinweis() {
        return Optional.ofNullable(problem);
    }

    @Override
    public synchronized void start() {
        if (thread == null) {
            thread = Thread.ofPlatform().daemon().name("eingang").unstarted(this::laufe);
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
                long beginn = System.nanoTime();
                try {
                    Zugriff.alsDienst(() -> {
                        sieNach();
                        return null;
                    });
                } catch (InterruptedException e) {
                    throw e;
                } catch (Exception e) {
                    // Meist ist die Datenbank kurz weg.
                    LOG.error("Der Eingang ließ sich nicht prüfen", e);
                }
                Duration dauer = Duration.ofNanos(System.nanoTime() - beginn);
                Duration pause = dauer.multipliedBy(PAUSE_JE_DAUER);
                Thread.sleep(pause.compareTo(takt) > 0 ? pause : takt);
            }
        } catch (InterruptedException e) {
            // Die Anwendung endet.
        }
    }

    private void sieNach() throws InterruptedException {
        try {
            Ablage ablage = dateiablage.ablage();
            ablage.legeOrdnerAn(Ordnerschema.EINGANG);
            // Bis zur Zuordnung sieht ein Dokument nur, wer es eingeliefert hat. Das ist hier der Verwalter.
            if (konten.ersterVerwalter().isEmpty()) {
                return;
            }
            Rundgang rundgang = new Rundgang(ablage, aufnahme.eingangsquelle(), funde);
            rundgang.sieDurch(Ordnerschema.EINGANG);
            rundgang.speichere();
            problem = rundgang.nichtLesbar() == 0
                    ? null
                    : Text.von("eingang.nichtLesbar", "anzahl", rundgang.nichtLesbar());
        } catch (AblageNichtErreichbar e) {
            problem = null;
        } catch (IOException e) {
            if (problem == null) {
                LOG.warn("Der Eingang lässt sich nicht anlegen oder lesen", e);
            }
            problem = Text.von("eingang.nichtLesbar", "anzahl", 1);
        }
    }
}
