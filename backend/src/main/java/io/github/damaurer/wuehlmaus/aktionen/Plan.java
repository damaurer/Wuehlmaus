package io.github.damaurer.wuehlmaus.aktionen;

import java.util.Set;
import java.util.UUID;

/**
 * Eine Änderung, zu der die Person noch gefragt wird.
 *
 * @param vorschau alles, was sich ändert. Was hier fehlt, erfährt die Person nicht
 * @param dokumente alle, die sich ändern. Sieht die Person eines davon nicht mehr, gibt es die Karte für sie
 *     nicht mehr
 */
public record Plan<A>(Aktionsart<A> art, A angaben, Vorschau vorschau, Set<UUID> dokumente) {}
