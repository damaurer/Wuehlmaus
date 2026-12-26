package io.github.damaurer.wuehlmaus.erwartungen;

import io.github.damaurer.wuehlmaus.erwartungen.Entscheidungen.Entscheidung;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Ein Dokument, das zu einer Reihe gehören könnte.
 *
 * @param art zum Beispiel Kontoauszug
 * @param bekanntSeit ab da wusste die App, von wem es kommt und was es ist
 * @param besitz wem es gehört, leer, solange das nicht feststeht
 * @param nummern eigene Nummern, die darin eindeutig sind
 * @param entscheidung fehlt, wenn an diesem Dokument keine hängt
 */
record Reihendokument(
        UUID id,
        String absender,
        String art,
        LocalDate tag,
        Instant bekanntSeit,
        String besitz,
        Map<Nummernart, String> nummern,
        @Nullable Entscheidung entscheidung) {

    /** Woran sich zwei Reihen desselben Absenders unterscheiden lassen, das Genaueste zuerst. */
    enum Nummernart {
        VERTRAG,
        IBAN,
        KUNDE
    }

    /**
     * Gleichartige Dokumente eines Absenders für dieselben Personen.
     *
     * @param unklar Tage, an denen etwas kam, das zu dieser oder zu einer anderen Reihe gehört
     * @param nummer fehlt, wenn es nur eine Reihe gibt
     */
    record Reihe(
            List<Reihendokument> dokumente,
            List<LocalDate> unklar,
            @Nullable String nummer) {}
}
