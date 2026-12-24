package io.github.damaurer.wuehlmaus.assistent;

import java.util.Locale;
import org.jspecify.annotations.Nullable;

/** Stellen der App, zu denen eine Antwort führen kann. Steht kleingeschrieben in der Datenbank. */
enum Sprungziel {
    EINLESESTAND("Stand des Einlesens öffnen", "/dokumente/einlesen", null),
    EINSTELLUNGEN("Einstellungen öffnen", "/einstellungen", null),
    KONTO("Mein Konto öffnen", "/einstellungen", "konto"),
    PERSONEN("Personen öffnen", "/einstellungen", "personen"),
    LLM("Einstellungen des LLM öffnen", "/einstellungen", "llm");

    /**
     * Für die Oberfläche.
     *
     * @param text Beschriftung des Knopfs
     * @param adresse in der App
     * @param abschnitt dort, als {@code id} im HTML. Fehlt für den Anfang der Seite
     */
    public record Sprung(
            String text, String adresse, @Nullable String abschnitt) {}

    private final Sprung sprung;

    Sprungziel(String text, String adresse, @Nullable String abschnitt) {
        this.sprung = new Sprung(text, adresse, abschnitt);
    }

    Sprung sprung() {
        return sprung;
    }

    String gespeichert() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** @return {@code null} auch dann, wenn es die Stelle inzwischen nicht mehr gibt */
    static @Nullable Sprung aus(@Nullable String gespeichert) {
        for (Sprungziel ziel : values()) {
            if (ziel.gespeichert().equals(gespeichert)) {
                return ziel.sprung;
            }
        }
        return null;
    }
}
