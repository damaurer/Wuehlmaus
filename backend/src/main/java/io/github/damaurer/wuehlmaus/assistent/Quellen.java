package io.github.damaurer.wuehlmaus.assistent;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BiFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Die Verweise auf Dokumente in einer Antwort. Das LLM schreibt sie als {@code [2]}. */
final class Quellen {

    /** Auch {@code [1, 2]} und {@code [Dokument 1]}, manche Modelle halten sich nicht genau daran. */
    static final Pattern MUSTER =
            Pattern.compile("\\[(?:(?:Dokument|Dok\\.|Quelle) ?)?(\\d{1,2}(?:(?:,| und) ?\\d{1,2})*)]");

    private static final Pattern FOLGE = Pattern.compile("(?:[ ,]{0,2}" + MUSTER.pattern() + ")+");

    private Quellen() {}

    /**
     * Schreibt alle Verweise als {@code [1][2]}. Was hintereinander steht, gilt als ein Verweis.
     *
     * @param waehle bekommt den Text seit dem vorigen Verweis und die genannten Nummern und liefert die, die
     *     stehen bleiben. Ohne eine einzige fällt der Verweis weg
     */
    static String bereinige(String text, BiFunction<String, Set<Integer>, Set<Integer>> waehle) {
        StringBuilder ergebnis = new StringBuilder();
        Matcher treffer = FOLGE.matcher(text);
        int ab = 0;
        while (treffer.find()) {
            String davor = text.substring(ab, treffer.start());
            Set<Integer> nummern = waehle.apply(davor, in(treffer.group()));
            ergebnis.append(davor);
            if (!nummern.isEmpty() && treffer.group().startsWith(" ")) {
                ergebnis.append(' ');
            }
            nummern.forEach(nr -> ergebnis.append('[').append(nr).append(']'));
            ab = treffer.end();
        }
        return ergebnis.append(text.substring(ab)).toString();
    }

    static Set<Integer> in(String text) {
        Set<Integer> ergebnis = new TreeSet<>();
        Matcher treffer = MUSTER.matcher(text);
        while (treffer.find()) {
            ergebnis.addAll(nummern(treffer.group(1)));
        }
        return ergebnis;
    }

    /** In einer späteren Antwort hätten die Nummern eine andere Bedeutung. */
    static String entferne(String text) {
        return FOLGE.matcher(text).replaceAll("");
    }

    private static List<Integer> nummern(String angabe) {
        return Pattern.compile("\\d+")
                .matcher(angabe)
                .results()
                .map(nr -> Integer.valueOf(nr.group()))
                .toList();
    }
}
