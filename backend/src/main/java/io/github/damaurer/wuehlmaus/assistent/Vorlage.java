package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.suche.Suche.Stelle;
import io.github.damaurer.wuehlmaus.suche.Suche.Treffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Was das LLM zu einer Frage aus den Dokumenten zu lesen bekommt: wenige Textstellen, nach Dokumenten
 * nummeriert. Unter dieser Nummer nennt es sie als Quelle.
 *
 * @param dokumente je Dokument seine Textstellen samt Überschrift, das mit der Nummer 1 zuerst
 */
record Vorlage(List<String> dokumente) {

    static final Vorlage LEER = new Vorlage(List.of());

    /**
     * Zuerst die beste Stelle jedes Dokuments, dann die zweitbesten, solange Platz ist.
     *
     * @param zeichen so lang dürfen alle Textstellen zusammen sein. Die allererste kommt immer mit
     */
    static Vorlage aus(List<Treffer> treffer, int zeichen) {
        List<List<Stelle>> gewaehlt = new ArrayList<>();
        treffer.forEach(t -> gewaehlt.add(new ArrayList<>()));
        int laenge = 0;
        int runden = treffer.stream().mapToInt(t -> t.stellen().size()).max().orElse(0);
        for (int runde = 0; runde < runden; runde++) {
            for (int i = 0; i < treffer.size(); i++) {
                List<Stelle> stellen = treffer.get(i).stellen();
                // Wer schon bei der besten Stelle leer ausging, bekommt keine schlechtere.
                if (runde >= stellen.size() || gewaehlt.get(i).size() < runde) {
                    continue;
                }
                Stelle stelle = stellen.get(runde);
                if (laenge > 0 && laenge + stelle.text().length() > zeichen) {
                    continue;
                }
                laenge += stelle.text().length();
                gewaehlt.get(i).add(stelle);
            }
        }
        List<String> texte = new ArrayList<>();
        for (int i = 0; i < treffer.size(); i++) {
            texte.add(
                    gewaehlt.get(i).isEmpty()
                            ? ""
                            : schreibe(i + 1, treffer.get(i).dokument(), gewaehlt.get(i)));
        }
        return new Vorlage(List.copyOf(texte));
    }

    private static String schreibe(int nr, Dokument dokument, List<Stelle> stellen) {
        String besitzer = dokument.gemeinsam() || dokument.besitzer().isEmpty()
                ? "allen"
                : String.join(" und ", dokument.besitzer());
        StringBuilder text = new StringBuilder("[%d] %s, gehört %s".formatted(nr, dokument.titel(), besitzer));
        if (dokument.notiz() != null) {
            text.append(". Das ist eine Notiz, die jemand aus dem Haushalt geschrieben hat");
        }
        stellen.forEach(stelle -> text.append(dokument.notiz() == null ? "\nSeite " + stelle.seite() + ":\n" : ":\n")
                .append(stelle.text()));
        return text.toString();
    }

    boolean leer() {
        return dokumente.stream().allMatch(String::isEmpty);
    }

    /** Leer, wenn das LLM unter dieser Nummer nichts bekommen hat. */
    Optional<String> zu(int nr) {
        return nr < 1 || nr > dokumente.size() || dokumente.get(nr - 1).isEmpty()
                ? Optional.empty()
                : Optional.of(dokumente.get(nr - 1));
    }

    String alles() {
        return String.join("\n\n", dokumente.stream().filter(d -> !d.isEmpty()).toList());
    }
}
