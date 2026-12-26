package io.github.damaurer.wuehlmaus.notfall;

import java.util.Locale;
import org.jspecify.annotations.Nullable;

/** Wonach die Mappe geordnet ist, in dieser Reihenfolge. Steht kleingeschrieben in der Datenbank. */
public enum Notfallthema {
    KONTEN,
    VERSICHERUNGEN,
    /** Auch Verfügungen und Testamente */
    VOLLMACHTEN,
    VERTRAEGE,
    /** Urkunden, Ausweise, Grundbuch und Ähnliches */
    WICHTIGES;

    String gespeichert() {
        return name().toLowerCase(Locale.ROOT);
    }

    static @Nullable Notfallthema aus(@Nullable String gespeichert) {
        return gespeichert == null ? null : valueOf(gespeichert.toUpperCase(Locale.ROOT));
    }
}
