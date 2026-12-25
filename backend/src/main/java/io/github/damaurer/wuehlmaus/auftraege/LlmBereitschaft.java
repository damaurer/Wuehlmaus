package io.github.damaurer.wuehlmaus.auftraege;

/**
 * Sagt der Warteschlange, ob Aufträge starten dürfen, die das LLM brauchen. Ohne eine Bean dieses
 * Typs warten sie.
 */
@FunctionalInterface
public interface LlmBereitschaft {

    /** Wird sehr oft gefragt und muss sofort antworten, also aus einem gemerkten Stand. */
    boolean bereit();

    /**
     * Ob statt des LLM das Ersatzmodell arbeiten soll. Zählt nur, wenn {@link #bereit()} nicht gilt, und nur für
     * Arten mit {@link Auftragsart#gehtMitErsatzmodell()}. Muss ebenso schnell antworten.
     */
    default boolean ersatzBereit() {
        return false;
    }
}
