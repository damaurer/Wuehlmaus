package io.github.damaurer.wuehlmaus.auftraege;

/**
 * Sagt der Warteschlange, ob Aufträge starten dürfen, die das LLM brauchen. Ohne eine Bean dieses
 * Typs warten sie.
 */
@FunctionalInterface
public interface LlmBereitschaft {

    /** Wird sehr oft gefragt und muss sofort antworten, also aus einem gemerkten Stand. */
    boolean bereit();
}
