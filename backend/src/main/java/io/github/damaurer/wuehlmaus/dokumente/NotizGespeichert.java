package io.github.damaurer.wuehlmaus.dokumente;

import java.util.UUID;

/** Der Text dieser Notiz ist neu. Kommt in der Transaktion, die ihn speichert, mit {@code Zugriff.alsDienst}. */
public record NotizGespeichert(UUID dokument, String text) {}
