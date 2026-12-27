package io.github.damaurer.wuehlmaus.auftraege;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/**
 * Weiß, ob gerade jemand im Chat auf eine Antwort wartet oder der Verbindungstest des LLM läuft, ohne den
 * es keine gibt. So lange ruht Hintergrundarbeit, die dafür Platz macht, siehe
 * {@link Auftragsart#machtPlatz()}.
 */
@Component
public class Chatvorrang {

    private final AtomicInteger wartende = new AtomicInteger();
    private final List<Runnable> beiBeginn = new CopyOnWriteArrayList<>();
    private final List<Runnable> beiEnde = new CopyOnWriteArrayList<>();

    /** Zu jedem Aufruf gehört genau einmal {@link #beende()}, sonst ruht die Arbeit bis zum Neustart. */
    public void beginne() {
        wartende.incrementAndGet();
        beiBeginn.forEach(Runnable::run);
    }

    public void beende() {
        beiEnde.forEach(Runnable::run);
        wartende.decrementAndGet();
    }

    /** Auch was kein Auftrag ist, aber rechnet und warten kann, sollte das vorher fragen. */
    public boolean gilt() {
        return wartende.get() > 0;
    }

    /** Läuft bei jeder Frage und darf nicht warten. Dann gilt der Vorrang schon. */
    void beiBeginn(Runnable reaktion) {
        beiBeginn.add(reaktion);
    }

    /** Läuft nach jeder Antwort und darf nicht warten. Der Vorrang gilt dann noch. */
    public void beiEnde(Runnable reaktion) {
        beiEnde.add(reaktion);
    }
}
