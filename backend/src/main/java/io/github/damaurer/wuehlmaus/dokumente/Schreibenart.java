package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.api.Text;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

/** Was die App zu einem Dokument schreiben kann. Steht kleingeschrieben in der Datenbank. */
public enum Schreibenart {
    KUENDIGUNG(" Kündigung"),
    REKLAMATION(" Reklamation"),
    /** Eine neue Anschrift oder Bankverbindung */
    AENDERUNG(" Änderungsmitteilung");

    private final String zusatz;

    Schreibenart(String zusatz) {
        this.zusatz = zusatz;
    }

    /** Steht im Namen der Datei hinter dem Titel des Dokuments. */
    String zusatz() {
        return zusatz;
    }

    /** Immer auf Deutsch, wie das Schreiben selbst. */
    public String wort() {
        return zusatz.strip();
    }

    public Text text() {
        return switch (this) {
            case KUENDIGUNG -> Text.von("schreiben.art.kuendigung");
            case REKLAMATION -> Text.von("schreiben.art.reklamation");
            case AENDERUNG -> Text.von("schreiben.art.aenderung");
        };
    }

    public String gespeichert() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static @Nullable Schreibenart aus(@Nullable String gespeichert) {
        return gespeichert == null ? null : valueOf(gespeichert.toUpperCase(Locale.ROOT));
    }
}
