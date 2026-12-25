package io.github.damaurer.wuehlmaus.auftraege;

import java.util.Map;
import java.util.UUID;

/**
 * Ein Auftrag, der gerade ausgeführt wird.
 *
 * @param versuch zählt ab 1
 */
public record Auftrag(UUID id, String art, Map<String, String> angaben, int versuch) {

    static final int VERSUCHE = 5;

    /** Scheitert auch dieser, gilt der Auftrag als gescheitert. */
    public boolean letzterVersuch() {
        return versuch >= VERSUCHE;
    }
}
