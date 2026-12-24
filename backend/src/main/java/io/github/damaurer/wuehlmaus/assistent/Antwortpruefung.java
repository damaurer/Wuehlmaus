package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Beleglage;
import io.github.damaurer.wuehlmaus.suche.Suche.Marke;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Vergleicht eine Antwort mit den Textstellen, die das LLM dafür bekommen hat. Das ist reiner
 * Textvergleich: Steht eine Nummer dort, gehört aber zu etwas anderem, fällt das hier nicht auf.
 *
 * @param text mit einheitlichen Verweisen
 * @param quellen Nummern der Dokumente, auf die sich die Antwort beruft
 * @param unbelegt Nummern, Beträge und Daten in {@code text}, die in keiner Textstelle stehen
 * @param beleglage fehlt, wenn es nichts zu belegen gab
 */
record Antwortpruefung(
        String text,
        Set<Integer> quellen,
        List<Marke> unbelegt,
        @Nullable Beleglage beleglage) {

    /** Diesen Satz schreibt das LLM laut seiner Anweisung, wenn es keine Antwort findet. */
    static final String NICHTS_GEFUNDEN = "Dazu habe ich in deinen Dokumenten nichts gefunden.";

    private static final Pattern FAND_NICHTS = Pattern.compile("nichts (\\p{L}+ )?gefunden", Pattern.CASE_INSENSITIVE);

    /** @param bekannt was die Person selbst geschrieben hat oder schon verglichen ist */
    static Antwortpruefung pruefe(String antwort, Vorlage vorlage, String bekannt) {
        Map<Integer, Zahlen> dokumente = new TreeMap<>();
        for (int nr = 1; nr <= vorlage.dokumente().size(); nr++) {
            int nummer = nr;
            vorlage.zu(nr).ifPresent(stellen -> dokumente.put(nummer, new Zahlen(stellen + "\n" + bekannt)));
        }
        Zahlen schonBekannt = new Zahlen(bekannt);
        String text = Quellen.bereinige(antwort, (davor, genannt) -> waehle(davor, genannt, dokumente, schonBekannt))
                .strip();
        boolean fandNichts = FAND_NICHTS.matcher(text).find();
        if (Quellen.in(text).isEmpty() && !fandNichts) {
            text += enthalten(text, dokumente, schonBekannt).stream()
                    .findFirst()
                    .map(nr -> " [" + nr + "]")
                    .orElse("");
        }
        Set<Integer> quellen = Quellen.in(text);
        Beleglage lage = null;
        if (!quellen.isEmpty()) {
            lage = Beleglage.BELEGT;
        } else if (fandNichts) {
            lage = Beleglage.NICHTS_GEFUNDEN;
        } else if (!dokumente.isEmpty() && !text.isEmpty()) {
            lage = Beleglage.OHNE_QUELLE;
        }
        List<Marke> unbelegt = new Zahlen(vorlage.alles() + "\n" + bekannt).fehlende(text);
        return new Antwortpruefung(text, quellen, unbelegt, lage);
    }

    /**
     * Kleine Modelle nennen gern alle Dokumente oder ein falsches. Stehen im Satz Nummern, bleiben nur
     * Dokumente, in denen sie vorkommen.
     */
    private static Set<Integer> waehle(
            String satz, Set<Integer> genannt, Map<Integer, Zahlen> dokumente, Zahlen schonBekannt) {
        Set<Integer> gueltig = new TreeSet<>(genannt);
        gueltig.retainAll(dokumente.keySet());
        Set<Integer> enthalten = enthalten(satz, dokumente, schonBekannt);
        if (enthalten.isEmpty()) {
            return gueltig;
        }
        Set<Integer> beides = new TreeSet<>(enthalten);
        beides.retainAll(gueltig);
        return beides.isEmpty() ? Set.of(enthalten.iterator().next()) : beides;
    }

    /** In welchen Dokumenten alle Angaben dieses Texts stehen. Leer, wenn er nur schon bekannte enthält. */
    private static Set<Integer> enthalten(String text, Map<Integer, Zahlen> dokumente, Zahlen schonBekannt) {
        Set<Integer> ergebnis = new TreeSet<>();
        if (!schonBekannt.fehlende(text).isEmpty()) {
            dokumente.forEach((nr, zahlen) -> {
                if (zahlen.fehlende(text).isEmpty()) {
                    ergebnis.add(nr);
                }
            });
        }
        return ergebnis;
    }
}
