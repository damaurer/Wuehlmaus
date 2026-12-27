package io.github.damaurer.wuehlmaus.websuche;

import java.net.URI;
import java.util.Locale;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Der eingestellte Suchdienst, so wie er in der Tabelle {@code einstellung} steht.
 *
 * @param adresse nur bei {@link Anbieter#SEARXNG}
 * @param zugang Id des Schlüssels in {@code Zugaenge}, nur bei {@link Anbieter#BRAVE}
 * @param ausserhalbBestaetigt der Verwalter weiß, dass der Suchdienst außerhalb des Heimnetzes steht
 */
record Websucheinstellung(
        Anbieter anbieter, @Nullable URI adresse, @Nullable UUID zugang, boolean ausserhalbBestaetigt) {

    enum Anbieter {
        /** Eine eigene Suche, die ihrerseits mehrere Suchmaschinen fragt */
        SEARXNG,
        BRAVE;

        String gespeichert() {
            return name().toLowerCase(Locale.ROOT);
        }
    }
}
