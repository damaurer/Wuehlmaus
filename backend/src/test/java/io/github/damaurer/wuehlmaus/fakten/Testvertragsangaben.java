package io.github.damaurer.wuehlmaus.fakten;

import java.util.ArrayList;
import java.util.List;

/** Für Tests anderer Module: was die festen Muster in einem Text über einen Vertrag finden. */
public final class Testvertragsangaben {

    /** @param wert so wie im Text, {@code vergleichswert} so wie in der Datenbank */
    public record Angabe(int seite, int anfang, int ende, String wert, String vergleichswert) {}

    private Testvertragsangaben() {}

    public static List<Angabe> in(List<String> texte) {
        List<Seite> seiten = new ArrayList<>();
        for (String text : texte) {
            seiten.add(new Seite(seiten.size() + 1, text));
        }
        return Vertragsmuster.in(seiten).stream()
                .map(fakt -> new Angabe(fakt.seite(), fakt.anfang(), fakt.ende(), fakt.wert(), fakt.vergleichswert()))
                .toList();
    }
}
