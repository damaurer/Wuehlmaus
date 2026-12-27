package io.github.damaurer.wuehlmaus.aktionen;

import io.github.damaurer.wuehlmaus.api.Text;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * @param titel was geschieht, etwa „Titel ändern“
 * @param hinweis worauf die Person vorher achten soll, fehlt meistens
 */
public record Vorschau(
        Text titel, List<Aenderung> aenderungen, @Nullable Text hinweis) {

    public Vorschau(Text titel, List<Aenderung> aenderungen) {
        this(titel, aenderungen, null);
    }

    /**
     * @param was etwa „Titel“
     * @param vorher fehlt, wenn es noch nichts gibt
     * @param nachher fehlt, wenn danach nichts mehr da ist
     */
    public record Aenderung(
            Text was, @Nullable Text vorher, @Nullable Text nachher) {

        /** Für Werte, die in jeder Sprache gleich heißen, etwa Titel und Nummern. */
        public Aenderung(Text was, @Nullable String vorher, @Nullable String nachher) {
            this(was, wortlaut(vorher), wortlaut(nachher));
        }

        private static @Nullable Text wortlaut(@Nullable String text) {
            return text == null ? null : Text.von("allgemein.wortlaut", "text", text);
        }
    }
}
