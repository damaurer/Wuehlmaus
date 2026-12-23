package io.github.damaurer.wuehlmaus.texte;

import java.util.UUID;

/**
 * In der Tabelle {@code seite} steht neuer Text dieses Dokuments. Kommt in der Transaktion, die ihn
 * speichert. Bei langen Scans kommt es mehrmals, jeweils nach einigen Seiten.
 */
public record TextGelesen(UUID dokument) {}
