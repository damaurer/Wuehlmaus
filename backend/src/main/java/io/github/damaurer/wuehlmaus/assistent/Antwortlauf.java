package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Karte;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Nachricht;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.jspecify.annotations.Nullable;

/**
 * Eine Antwort, die gerade entsteht. Beliebig viele Geräte sehen ihr zu, jedes in seinem Tempo. Sie
 * entsteht auch weiter, wenn niemand mehr zusieht.
 */
class Antwortlauf {

    /**
     * @param karten nur beim ersten Mal, sobald sie feststehen
     * @param ende die fertige Nachricht, fehlt, solange noch Text kommen kann
     */
    record Stand(
            @Nullable List<Karte> karten,
            String neu,
            @Nullable Nachricht ende) {}

    private final UUID gespraech;
    private final UUID nachricht;
    private final CompletableFuture<Void> geschrieben = new CompletableFuture<>();
    private final StringBuilder text = new StringBuilder();
    private @Nullable List<Karte> karten;
    private boolean abgebrochen;
    private @Nullable Text grund;
    private @Nullable Nachricht ende;

    Antwortlauf(UUID gespraech, UUID nachricht) {
        this.gespraech = gespraech;
        this.nachricht = nachricht;
    }

    UUID gespraech() {
        return gespraech;
    }

    UUID nachricht() {
        return nachricht;
    }

    /** Vor dem ersten Text aufrufen, auch wenn es keine gibt. */
    synchronized void zeige(List<Karte> gefunden) {
        karten = gefunden;
        notifyAll();
    }

    synchronized List<Karte> karten() {
        return karten == null ? List.of() : karten;
    }

    /** Nach einem Abbruch kommt nichts mehr dazu. */
    synchronized void ergaenze(String neu) {
        if (abgebrochen) {
            return;
        }
        text.append(neu);
        notifyAll();
    }

    synchronized String text() {
        return text.toString();
    }

    /** @param hinweis für die Oberfläche, fehlt, wenn die Person selbst abgebrochen hat */
    void brichAb(@Nullable Text hinweis) {
        synchronized (this) {
            if (abgebrochen) {
                return;
            }
            abgebrochen = true;
            grund = hinweis;
        }
        geschrieben.complete(null);
    }

    /** Endet mit dem letzten Wort des LLM, seinem Fehler oder sobald jemand abbricht. */
    CompletableFuture<Void> geschrieben() {
        return geschrieben;
    }

    synchronized boolean abgebrochen() {
        return abgebrochen;
    }

    synchronized @Nullable Text grund() {
        return grund;
    }

    synchronized void beende(Nachricht fertig) {
        ende = fertig;
        notifyAll();
    }

    /**
     * Wartet höchstens so lange, bis es nach den ersten {@code ab} Zeichen etwas Neues gibt.
     *
     * @param mitKarten der Aufrufer hat die Karten schon
     */
    synchronized Stand warte(boolean mitKarten, int ab, Duration hoechstens) throws InterruptedException {
        long bis = System.nanoTime() + hoechstens.toNanos();
        while (bisher() <= ab && ende == null && (mitKarten || karten == null)) {
            long rest = Duration.ofNanos(bis - System.nanoTime()).toMillis();
            if (rest <= 0) {
                break;
            }
            wait(rest);
        }
        return new Stand(mitKarten ? null : karten, text.substring(ab, Math.max(ab, bisher())), ende);
    }

    /** Ein halbes Zeichen am Ende, etwa von einem Emoji, zählt erst mit seiner zweiten Hälfte. */
    private int bisher() {
        int laenge = text.length();
        return laenge > 0 && Character.isHighSurrogate(text.charAt(laenge - 1)) ? laenge - 1 : laenge;
    }
}
