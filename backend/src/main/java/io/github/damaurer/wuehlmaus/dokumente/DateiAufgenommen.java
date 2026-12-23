package io.github.damaurer.wuehlmaus.dokumente;

import java.util.UUID;

/**
 * Eine neue, geänderte oder wiedergefundene Datei gehört jetzt zu diesem Dokument. Kommt in der
 * Transaktion, die sie aufnimmt, und auch dann, wenn der Inhalt schon bekannt war.
 */
public record DateiAufgenommen(UUID dokument) {}
