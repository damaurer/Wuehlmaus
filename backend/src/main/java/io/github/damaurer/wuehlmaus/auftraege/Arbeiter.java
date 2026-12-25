package io.github.damaurer.wuehlmaus.auftraege;

import io.github.damaurer.wuehlmaus.auftraege.Auftragsart.Abschluss;
import io.github.damaurer.wuehlmaus.auftraege.Warteschlange.Uebernommen;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Führt Aufträge aus, solange die Anwendung läuft.
 *
 * <p>Mehrere Threads holen sich je einen Auftrag nach dem anderen, einer davon nur solche für das LLM:
 * Es rechnet ohnehin eines nach dem anderen, und lange Antworten halten so nichts anderes auf. Ein
 * weiterer Thread, der Takt, verlängert die Sperren, unterbricht zu lange Arbeit und stellt Tagesaufgaben
 * ein. Startet als Letztes und endet als Erstes, damit alles andere noch da ist.
 *
 * <p>Fragt jemand etwas im Chat, unterbricht das sofort alle Arbeit, die dafür Platz macht.
 */
@Component
class Arbeiter implements SmartLifecycle {

    private static final Logger LOG = LoggerFactory.getLogger(Arbeiter.class);

    private static final Duration PAUSE_NACH_STOERUNG = Duration.ofSeconds(10);
    /** Docker beendet einen Container nach 10 Sekunden gewaltsam. */
    private static final Duration GEDULD_BEIM_BEENDEN = Duration.ofSeconds(5);

    private final Warteschlange warteschlange;
    private final Auftragsarten arten;
    private final Tagesplan tagesplan;
    private final ObjectProvider<LlmBereitschaft> llm;
    private final Chatvorrang vorrang;
    private final int gleichzeitig;
    private final Duration nachfrage;
    private final Duration takt;

    private final Set<Lauf> laeufe = ConcurrentHashMap.newKeySet();
    private final List<Thread> threads = new ArrayList<>();

    private volatile boolean laeuft;

    Arbeiter(
            Warteschlange warteschlange,
            Auftragsarten arten,
            Tagesplan tagesplan,
            ObjectProvider<LlmBereitschaft> llm,
            Chatvorrang vorrang,
            @Value("${wuehlmaus.auftraege.gleichzeitig}") int gleichzeitig,
            @Value("${wuehlmaus.auftraege.nachfrage}") Duration nachfrage,
            @Value("${wuehlmaus.auftraege.sperrdauer}") Duration sperrdauer) {
        this.warteschlange = warteschlange;
        this.arten = arten;
        this.tagesplan = tagesplan;
        this.llm = llm;
        this.vorrang = vorrang;
        this.gleichzeitig = gleichzeitig;
        this.nachfrage = nachfrage;
        this.takt = sperrdauer.dividedBy(4);
        vorrang.beiBeginn(() -> laeufe.forEach(Lauf::machePlatz));
    }

    @Override
    public synchronized void start() {
        if (laeuft) {
            return;
        }
        laeuft = true;
        threads.add(Thread.ofPlatform().name("auftraege-takt").start(() -> wiederhole(this::takt)));
        for (int i = 1; i <= gleichzeitig; i++) {
            threads.add(Thread.ofPlatform().name("auftraege-" + i).start(() -> wiederhole(() -> arbeite(false))));
        }
        // Nur in einem virtuellen Thread trennt eine Unterbrechung sofort die Verbindung zum LLM. Sonst
        // wartete er auf die ganze Antwort, und das LLM schriebe sie zu Ende.
        threads.add(Thread.ofVirtual().name("auftraege-llm").start(() -> wiederhole(() -> arbeite(true))));
    }

    @Override
    public synchronized void stop() {
        laeuft = false;
        threads.forEach(Thread::interrupt);
        long ende = System.nanoTime() + GEDULD_BEIM_BEENDEN.toNanos();
        try {
            for (Thread thread : threads) {
                thread.join(Duration.ofNanos(Math.max(0, ende - System.nanoTime())));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        threads.clear();
    }

    @Override
    public boolean isRunning() {
        return laeuft;
    }

    /** Eine Runde gibt zurück, wie lange bis zur nächsten zu warten ist. */
    @FunctionalInterface
    private interface Runde {
        Duration laufe();
    }

    private void wiederhole(Runde runde) {
        while (laeuft) {
            Duration pause;
            try {
                pause = Zugriff.alsDienst(runde::laufe);
            } catch (Throwable e) {
                // Meist ist die Datenbank kurz weg. Der Thread muss das überstehen.
                if (!laeuft) {
                    return;
                }
                LOG.error("Hintergrundarbeit gestört, weiter in {} Sekunden", PAUSE_NACH_STOERUNG.toSeconds(), e);
                pause = PAUSE_NACH_STOERUNG;
            }
            try {
                Thread.sleep(pause);
            } catch (InterruptedException e) {
                // Beim Beenden ist laeuft schon false, sonst war es eine verspätete Unterbrechung.
            }
        }
    }

    private Duration takt() {
        for (Lauf lauf : laeufe) {
            if (!lauf.unterbrichWennUeberfaellig()) {
                warteschlange.verlaengere(lauf.arbeit);
            }
        }
        int abgebrochen = warteschlange.beendeAbgebrochene();
        if (abgebrochen > 0) {
            LOG.error("Aufträge endgültig gescheitert, weil das Backend jedes Mal mittendrin endete: {}", abgebrochen);
        }
        tagesplan.stelleFaelligeEin();
        return takt;
    }

    private Duration arbeite(boolean mitLlm) {
        Set<String> ohne = vorrang.gilt() ? arten.machenPlatz() : Set.of();
        if (mitLlm) {
            LlmBereitschaft bereitschaft = llm.getIfAvailable();
            if (vorrang.gilt() || bereitschaft == null) {
                return nachfrage;
            }
            if (!bereitschaft.bereit()) {
                if (!bereitschaft.ersatzBereit()) {
                    return nachfrage;
                }
                ohne = arten.nurMitLlm();
            }
        }
        Optional<Uebernommen> naechster = warteschlange.uebernimm(mitLlm, ohne);
        if (naechster.isEmpty()) {
            return nachfrage;
        }
        fuehreAus(naechster.get());
        return Duration.ZERO;
    }

    private void fuehreAus(Uebernommen arbeit) {
        Lauf lauf = null;
        try {
            Auftragsart art = arten.zu(arbeit.auftrag().art());
            lauf = new Lauf(arbeit, art.hoechstdauer(), art.machtPlatz());
            laeufe.add(lauf);
            if (vorrang.gilt()) {
                // Die Frage kam nach dem Übernehmen, und womöglich, bevor der Lauf in der Liste stand.
                lauf.machePlatz();
            }
            Abschluss abschluss = art.fuehreAus(arbeit.auftrag());
            if (lauf.beende()) {
                throw new TimeoutException("Höchstdauer überschritten");
            }
            Thread.interrupted(); // Kam die Unterbrechung erst nach getaner Arbeit, gilt das Ergebnis trotzdem.
            boolean fertig = warteschlange.schliesseAb(
                    arbeit, abschluss, art.taeglichUm().isPresent());
            if (!fertig) {
                LOG.warn(
                        "Auftrag {} ({}) war nicht mehr gesperrt, sein Ergebnis ist verworfen",
                        arbeit.auftrag().id(),
                        arbeit.auftrag().art());
            }
        } catch (Throwable fehler) {
            boolean ueberfaellig = lauf != null && lauf.beende();
            Thread.interrupted(); // Sonst gibt der Verbindungspool keine Verbindung mehr heraus.
            if (!ueberfaellig && (!laeuft || (lauf != null && lauf.hatPlatzGemacht()))) {
                warteschlange.gibZurueck(arbeit);
                return;
            }
            melde(arbeit, fehler);
            warteschlange.vermerkeFehler(arbeit, fehler);
        } finally {
            if (lauf != null) {
                laeufe.remove(lauf);
            }
        }
    }

    private static void melde(Uebernommen arbeit, Throwable fehler) {
        Auftrag auftrag = arbeit.auftrag();
        if (Warteschlange.letzterVersuch(arbeit)) {
            LOG.error("Auftrag {} ({}) endgültig gescheitert", auftrag.id(), auftrag.art(), fehler);
        } else {
            LOG.warn("Auftrag {} ({}) gescheitert, Versuch {}", auftrag.id(), auftrag.art(), auftrag.versuch(), fehler);
        }
    }

    /** Die laufende Arbeit eines Threads. Unterbrochen wird sie nur, solange sie wirklich noch läuft. */
    private static final class Lauf {

        private final Uebernommen arbeit;
        private final Thread thread = Thread.currentThread();
        private final long beginn = System.nanoTime();
        private final Duration hoechstdauer;
        private final boolean machtPlatz;
        private boolean beendet;
        private boolean ueberfaellig;
        private boolean hatPlatzGemacht;

        Lauf(Uebernommen arbeit, Duration hoechstdauer, boolean machtPlatz) {
            this.arbeit = arbeit;
            this.hoechstdauer = hoechstdauer;
            this.machtPlatz = machtPlatz;
        }

        /** Unterbricht einmal. Arbeit, die darauf nicht reagiert, läuft weiter bis zur Höchstdauer. */
        synchronized void machePlatz() {
            if (machtPlatz && !beendet && !ueberfaellig && !hatPlatzGemacht) {
                hatPlatzGemacht = true;
                thread.interrupt();
            }
        }

        synchronized boolean hatPlatzGemacht() {
            return hatPlatzGemacht;
        }

        /** Die Sperre überfälliger Arbeit wird nicht verlängert, auch wenn sie nicht aufhört. */
        synchronized boolean unterbrichWennUeberfaellig() {
            if (!beendet && !ueberfaellig && System.nanoTime() - beginn > hoechstdauer.toNanos()) {
                ueberfaellig = true;
                thread.interrupt();
            }
            return ueberfaellig;
        }

        /** Danach kommt keine Unterbrechung mehr, außer beim Beenden der Anwendung. */
        synchronized boolean beende() {
            beendet = true;
            return ueberfaellig;
        }
    }
}
