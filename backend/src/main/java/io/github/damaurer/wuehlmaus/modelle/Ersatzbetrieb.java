package io.github.damaurer.wuehlmaus.modelle;

import io.github.damaurer.wuehlmaus.auftraege.LlmBereitschaft;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.OptionalInt;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Sagt der Hintergrundarbeit, welches Modell gerade für sie da ist. Fehlt das eingestellte LLM, wartet sie. Erst
 * nach der Wartezeit übernimmt das {@link Ersatzmodell}, was es kann, ohne eingestelltes LLM sofort.
 *
 * <p>Im Chat wartet niemand, dort springt das Ersatzmodell gleich ein.
 */
@Component
public class Ersatzbetrieb implements LlmBereitschaft {

    private final Llm llm;
    private final Ersatzmodell ersatzmodell;
    private final Ausfall ausfall;
    private final Weckdienst weckdienst;
    private final Clock uhr;
    private final Duration wartezeit;

    Ersatzbetrieb(
            Llm llm,
            Ersatzmodell ersatzmodell,
            Ausfall ausfall,
            Weckdienst weckdienst,
            Clock uhr,
            @Value("${wuehlmaus.ersatzmodell.wartezeit}") Duration wartezeit) {
        this.llm = llm;
        this.ersatzmodell = ersatzmodell;
        this.ausfall = ausfall;
        this.weckdienst = weckdienst;
        this.uhr = uhr;
        this.wartezeit = wartezeit;
    }

    /**
     * Ein Modell für die Dauer eines Auftrags. Fällt es aus, scheitert der Versuch. Zum anderen wechselt erst der
     * nächste.
     */
    public final class Modellwahl {

        private final boolean ersatz;

        private Modellwahl(boolean ersatz) {
            this.ersatz = ersatz;
        }

        /** Es ist das Ersatzmodell. Dann soll das eingestellte LLM später nachprüfen. */
        public boolean ersatz() {
            return ersatz;
        }

        /** Wie {@link Llm#antworteImFormat}. */
        public String antworteImFormat(String anweisung, String text, String schema) throws LlmNichtBereit {
            return ersatz
                    ? ersatzmodell.antworteImFormat(anweisung, text, schema)
                    : llm.antworteImFormat(anweisung, text, schema);
        }

        /** Wie {@link Llm#textlaenge}. */
        public OptionalInt textlaenge() {
            return ersatz ? OptionalInt.of(Ersatzmodell.TEXTLAENGE) : llm.textlaenge();
        }
    }

    public Modellwahl waehle() throws LlmNichtBereit {
        if (!llm.bereit() && ersatzBereit()) {
            return new Modellwahl(true);
        }
        llm.modell(); // Sagt auch, warum es keines gibt.
        return new Modellwahl(false);
    }

    @Override
    public boolean bereit() {
        return llm.bereit();
    }

    @Override
    public boolean ersatzBereit() {
        if (!ersatzmodell.bereit()) {
            return false;
        }
        return switch (llm.stand().zustand()) {
            case NICHT_EINGESTELLT -> true;
            case NICHT_BEREIT ->
                uebernimmtAb().filter(ab -> !uhr.instant().isBefore(ab)).isPresent();
            case BEREIT, WIRD_GEPRUEFT -> false;
        };
    }

    /**
     * Seit wann das eingestellte LLM fehlt. Leer, wenn es da ist, keines eingestellt ist oder sein Rechner nur
     * schläft und für wartende Arbeit geweckt wird.
     */
    public Optional<Instant> fehltSeit() {
        return weckdienst.wecktFuerAufgaben() ? weckdienst.vergebensSeit() : ausfall.seit();
    }

    /** Ab wann das Ersatzmodell übernimmt, sofern es bereit ist. Leer, wenn nichts fehlt. */
    public Optional<Instant> uebernimmtAb() {
        return fehltSeit().map(seit -> seit.plus(wartezeit));
    }
}
