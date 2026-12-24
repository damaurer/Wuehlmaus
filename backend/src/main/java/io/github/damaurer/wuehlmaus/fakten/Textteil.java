package io.github.damaurer.wuehlmaus.fakten;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * So viel Text, wie das LLM auf einmal bekommt. Kurze Seiten kommen zusammen, lange werden geteilt.
 *
 * @param weiter wo der nächste Teil beginnt, fehlt beim letzten
 */
record Textteil(List<Stueck> stuecke, @Nullable Stelle weiter) {

    record Stelle(int seite, int zeichen) {}

    /** Ein zusammenhängendes Stück einer Seite. {@code anfang} und {@code ende} zählen im Text der Seite. */
    record Stueck(Seite seite, int anfang, int ende) {

        String text() {
            return seite.lesbar().substring(anfang, ende);
        }
    }

    /** @param seiten nur mit Text, der Reihe nach */
    static Textteil ab(Stelle beginn, List<Seite> seiten, int zeichen) {
        List<Stueck> stuecke = new ArrayList<>();
        int frei = zeichen;
        for (Seite seite : seiten) {
            int anfang = seite.nr() == beginn.seite() ? beginn.zeichen() : 0;
            int laenge = seite.text().length() - anfang;
            if (seite.nr() < beginn.seite() || laenge <= 0) {
                continue;
            }
            if (laenge <= frei) {
                stuecke.add(new Stueck(seite, anfang, seite.text().length()));
                frei -= laenge;
            } else if (stuecke.isEmpty()) {
                int zeilenende = seite.text().lastIndexOf('\n', anfang + zeichen);
                int ende = zeilenende > anfang + zeichen / 2 ? zeilenende : anfang + zeichen;
                return new Textteil(List.of(new Stueck(seite, anfang, ende)), new Stelle(seite.nr(), ende));
            } else {
                return new Textteil(List.copyOf(stuecke), new Stelle(seite.nr(), anfang));
            }
        }
        return new Textteil(List.copyOf(stuecke), null);
    }

    String text() {
        return stuecke.stream().map(Stueck::text).collect(Collectors.joining("\n\n"));
    }
}
