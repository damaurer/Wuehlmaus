package io.github.damaurer.wuehlmaus.auftraege;

import java.util.Optional;

/**
 * Erkennt die Ursache von Fehlern, die nur ein bestimmtes Modul kennt. Jede Bean dieses Typs wird von selbst gefunden.
 */
@FunctionalInterface
public interface Fehlerdeutung {

    /** @param fehler auch die Ausnahmen, die darin stecken, werden einzeln gefragt */
    Optional<Fehlerursache> deute(Throwable fehler);
}
