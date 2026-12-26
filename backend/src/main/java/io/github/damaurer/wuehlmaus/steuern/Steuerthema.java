package io.github.damaurer.wuehlmaus.steuern;

import java.util.Locale;
import org.jspecify.annotations.Nullable;

/** Wonach die Steuermappe sortiert ist, in dieser Reihenfolge. Steht kleingeschrieben in der Datenbank. */
public enum Steuerthema {
    EINKOMMEN(true),
    KAPITAL(true),
    ARBEIT(false),
    SPENDEN(true),
    HANDWERKER(false),
    VERSICHERUNGEN(true),
    GESUNDHEIT(false),
    KINDER(true),
    SONSTIGES(false);

    private final boolean jaehrlich;

    Steuerthema(boolean jaehrlich) {
        this.jaehrlich = jaehrlich;
    }

    /** Ob solche Belege in der Regel jedes Jahr kommen. */
    boolean jaehrlich() {
        return jaehrlich;
    }

    String gespeichert() {
        return name().toLowerCase(Locale.ROOT);
    }

    static @Nullable Steuerthema aus(@Nullable String gespeichert) {
        return gespeichert == null ? null : valueOf(gespeichert.toUpperCase(Locale.ROOT));
    }
}
