package io.github.damaurer.wuehlmaus.modelle;

import java.time.Duration;
import java.time.LocalTime;
import org.jspecify.annotations.Nullable;

/**
 * Wie der PC mit dem LLM zu wecken ist, so wie es in der Tabelle {@code einstellung} steht. Eine Frage im Chat weckt
 * ihn immer.
 *
 * @param mac klein und mit Doppelpunkten
 * @param hoechstensMinuten so lange darf er bis zur ersten Antwort brauchen
 * @param abDokumenten so viele wartende Dokumente wecken ihn auch ohne Frage. Fehlt, wenn wartende Arbeit das nicht
 *     soll, dann fehlt auch {@code taeglichUm}
 * @param taeglichUm dann weckt ihn schon ein einziges wartendes Dokument, damit keines ewig wartet
 * @param ruheVon Beginn der Zeit, in der ihn nur Fragen wecken. Fehlt zusammen mit {@code ruheBis}
 */
record Weckeinstellung(
        String mac,
        int hoechstensMinuten,
        @Nullable Integer abDokumenten,
        @Nullable LocalTime taeglichUm,
        @Nullable LocalTime ruheVon,
        @Nullable LocalTime ruheBis) {

    Duration hoechstens() {
        return Duration.ofMinutes(hoechstensMinuten);
    }

    /** Ob ihn auch wartende Arbeit weckt und nicht nur jemand im Chat. */
    boolean fuerAufgaben() {
        return abDokumenten != null;
    }

    /** Die Ruhezeit darf über Mitternacht gehen. */
    boolean ruht(LocalTime zeit) {
        if (ruheVon == null || ruheBis == null) {
            return false;
        }
        boolean nachBeginn = !zeit.isBefore(ruheVon);
        boolean vorEnde = zeit.isBefore(ruheBis);
        return ruheVon.isBefore(ruheBis) ? nachBeginn && vorEnde : nachBeginn || vorEnde;
    }
}
