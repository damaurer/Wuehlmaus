package io.github.damaurer.wuehlmaus.fakten;

import java.util.UUID;

/**
 * Zu einem Dokument sind Fakten dazugekommen. Kommt mit {@code Zugriff.alsDienst} in der Transaktion, die sie speichert,
 * und bei jedem Dokument mehrmals: erst mit dem, was feste Muster finden, dann mit dem, was das LLM liest.
 */
public record FaktenGelesen(UUID dokument) {}
