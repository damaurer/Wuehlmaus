package io.github.damaurer.wuehlmaus.aktionen;

import java.util.List;
import org.jspecify.annotations.Nullable;

/** @param titel was geschieht, etwa „Titel ändern“ */
public record Vorschau(String titel, List<Aenderung> aenderungen) {

    /**
     * @param was etwa „Titel“
     * @param vorher fehlt, wenn es noch nichts gibt
     * @param nachher fehlt, wenn danach nichts mehr da ist
     */
    public record Aenderung(
            String was, @Nullable String vorher, @Nullable String nachher) {}
}
