package io.github.damaurer.wuehlmaus.fakten;

import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Eine Angabe, die so in einem Dokument steht.
 *
 * @param seite zählt ab 1
 * @param anfang Stelle im Text der Seite. Bis {@code ende} steht dort genau {@code wert}
 * @param bezeichnung wie das LLM sie nennt, fehlt, wenn die Art schon alles sagt
 * @param vergleichswert unabhängig von der Schreibweise, siehe {@link Werte}
 * @param gueltigAb fehlt, wenn das Dokument dazu nichts sagt. Dann gilt sein Datum
 */
record Fakt(
        int seite,
        int anfang,
        int ende,
        Faktart art,
        @Nullable String bezeichnung,
        String wert,
        String vergleichswert,
        @Nullable LocalDate gueltigAb,
        @Nullable LocalDate gueltigBis) {

    /**
     * Wem eine Nummer gehört.
     *
     * @param person fehlt, wenn sie fremd ist oder für alle Besitzer des Dokuments gilt
     */
    record Zugehoerigkeit(boolean fremd, @Nullable UUID person) {}

    /** Ob die Prüfziffer stimmt. Bei Nummern ohne Prüfziffer immer {@code false}. */
    boolean pruefzifferStimmt() {
        return switch (art) {
            case IBAN -> Pruefziffern.iban(vergleichswert);
            case STEUER_ID -> Pruefziffern.steuerId(vergleichswert);
            default -> false;
        };
    }
}
