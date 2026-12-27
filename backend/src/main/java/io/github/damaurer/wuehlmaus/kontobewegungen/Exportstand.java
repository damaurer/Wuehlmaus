package io.github.damaurer.wuehlmaus.kontobewegungen;

import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * Wie weit ein Kontoexport ist.
 *
 * @param anzahl Buchungen darin
 * @param von Tag der ersten, fehlt ohne Buchungen
 */
public record Exportstand(
        Dokument dokument,
        Zustand zustand,
        long anzahl,
        @Nullable LocalDate von,
        @Nullable LocalDate bis) {

    public enum Zustand {
        GELESEN,
        /** Erst muss jemand sagen, welche Spalte was bedeutet */
        ZUORDNUNG_FEHLT
    }
}
