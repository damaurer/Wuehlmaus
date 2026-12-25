package io.github.damaurer.wuehlmaus.modelle;

import io.github.damaurer.wuehlmaus.api.Text;
import java.net.Proxy;
import java.net.URI;
import java.time.Duration;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Das kleine Modell im Container „Ersatzmodell“. Es antwortet im Chat, solange kein eingestelltes LLM zu
 * gebrauchen ist. Was es im Hintergrund übernimmt, regelt der {@link Ersatzbetrieb}.
 *
 * <p>Der Container hängt mit dem Backend in einem eigenen Netz ohne Internet, der Weg dorthin geht also nicht
 * über den Ausgang. Ein eigener Thread sieht nach, ob das Modell da ist. Alle anderen fragen nur den gemerkten
 * Stand.
 */
@Component
public class Ersatzmodell implements SmartLifecycle {

    private static final Logger LOG = LoggerFactory.getLogger(Ersatzmodell.class);

    /** Kleine Modelle wiederholen sich manchmal ohne Ende. */
    private static final int TOKEN_HOECHSTENS = 600;

    /** So viele Token passen zusammen hinein, wie {@code --ctx-size} in {@code compose.yaml}. */
    static final int TEXTLAENGE = 6144;

    private final Llm llm;
    private final @Nullable Verbindung verbindung;
    private final Duration pause;

    private volatile @Nullable Thread thread;
    private volatile boolean bereit;
    private volatile boolean geprueft;

    Ersatzmodell(
            Llm llm,
            @Value("${wuehlmaus.ersatzmodell.adresse}") String adresse,
            @Value("${wuehlmaus.ersatzmodell.nachsehen}") Duration pause) {
        this.llm = llm;
        this.pause = pause;
        verbindung = adresse.isBlank() ? null : new Verbindung(URI.create(adresse), "ersatzmodell", "", Proxy.NO_PROXY);
    }

    public boolean bereit() {
        return bereit;
    }

    /**
     * Antwortet immer in diesem Format.
     *
     * @param schema JSON-Schema
     */
    public ChatModel modell(String schema) {
        if (verbindung == null) {
            throw new IllegalStateException("Es gibt kein Ersatzmodell");
        }
        return verbindung.chatModell(verbindung
                .angaben(true)
                .maxTokens(TOKEN_HOECHSTENS)
                .outputSchema(schema)
                .build());
    }

    /** Wie {@link Llm#antworteImFormat}. */
    String antworteImFormat(String anweisung, String text, String schema) {
        ChatModel modell = modell(schema);
        return Llm.frage(modell, anweisung, text, modell.getOptions());
    }

    /** Dass gerade das Ersatzmodell antwortet, und warum. */
    public Optional<Text> aktiv() {
        if (!bereit || llm.bereit()) {
            return Optional.empty();
        }
        return Optional.of(llm.eingestellt() ? Text.von("ersatzmodell.aktiv") : Text.von("ersatzmodell.aktivOhneLlm"));
    }

    /** Warum es nicht einspringen könnte. */
    public Optional<Text> hinweis() {
        return geprueft && !bereit ? Optional.of(Text.von("ersatzmodell.nichtBereit")) : Optional.empty();
    }

    @Override
    public synchronized void start() {
        if (thread == null && verbindung != null) {
            thread = Thread.ofVirtual().name("ersatzmodell").unstarted(this::laufe);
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
            boolean neu = antwortet();
            if (thread != Thread.currentThread()) {
                return;
            }
            if (neu != bereit || !geprueft) {
                LOG.info(neu ? "Das Ersatzmodell ist bereit" : "Das Ersatzmodell ist nicht bereit");
            }
            bereit = neu;
            geprueft = true;
            try {
                Thread.sleep(pause);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    /** Fragt nur die Liste der Modelle ab. Eine Probe zu rechnen, weckte das schlafende Modell. */
    private boolean antwortet() {
        try {
            return !verbindung.modelle().isEmpty();
        } catch (RuntimeException e) {
            LOG.debug("Das Ersatzmodell antwortet nicht", e);
            return false;
        }
    }
}
