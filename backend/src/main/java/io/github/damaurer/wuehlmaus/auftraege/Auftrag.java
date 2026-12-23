package io.github.damaurer.wuehlmaus.auftraege;

import java.util.Map;
import java.util.UUID;

/**
 * Ein Auftrag, der gerade ausgeführt wird.
 *
 * @param versuch zählt ab 1
 */
public record Auftrag(UUID id, String art, Map<String, String> angaben, int versuch) {}
