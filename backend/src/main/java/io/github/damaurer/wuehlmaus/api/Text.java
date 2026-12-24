package io.github.damaurer.wuehlmaus.api;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Ein Text für die Oberfläche: Schlüssel und Werte statt eines fertigen Satzes. Den Satz dazu bildet das
 * Frontend aus der Sprachdatei der Person. So erscheint auch Gespeichertes nach einem Wechsel der Sprache in der
 * neuen.
 *
 * @param schluessel steht in {@code frontend/src/sprachen/de.json}, das prüft {@code SprachschluesselTest}
 * @param werte für die Platzhalter: Zahlen, Zeichenketten, andere Texte und Listen daraus. Jeder Eintrag einer
 *     Liste steht in einer eigenen Zeile
 */
public record Text(String schluessel, Map<String, Object> werte) {

    public Text {
        werte = Collections.unmodifiableMap(new LinkedHashMap<>(werte));
    }

    /**
     * @param schluessel als Zeichenkette im Quelltext, sonst fällt nicht auf, wenn er fehlt
     * @param namenUndWerte abwechselnd der Name eines Platzhalters und sein Wert
     */
    public static Text von(String schluessel, Object... namenUndWerte) {
        if (namenUndWerte.length % 2 != 0) {
            throw new IllegalArgumentException("Zu einem Platzhalter fehlt der Wert: " + schluessel);
        }
        Map<String, Object> werte = new LinkedHashMap<>();
        for (int i = 0; i < namenUndWerte.length; i += 2) {
            werte.put((String) namenUndWerte[i], namenUndWerte[i + 1]);
        }
        return new Text(schluessel, werte);
    }

    /** Beide Texte hintereinander, wie zwei Sätze eines Absatzes. */
    public Text dann(Text weiterer) {
        return von("allgemein.saetze", "erster", this, "zweiter", weiterer);
    }
}
