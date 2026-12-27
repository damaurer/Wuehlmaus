package io.github.damaurer.wuehlmaus.testsatz;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

/** Eine Zeile eines Testdokuments. Das Zeichen am Anfang legt fest, wie sie aussieht. */
record Zeile(Art art, List<String> zellen) {

    enum Art {
        UEBERSCHRIFT("# "),
        ZWISCHENTITEL("## "),
        KLEIN("~ "),
        RECHTS(">> "),
        MITTE("^ "),
        TABELLE("| "),
        ABSATZ("");

        private final String zeichen;

        Art(String zeichen) {
            this.zeichen = zeichen;
        }
    }

    static Zeile lies(String zeile) {
        Art art = Arrays.stream(Art.values())
                .filter(a -> zeile.startsWith(a.zeichen))
                .findFirst()
                .orElseThrow();
        String inhalt = zeile.substring(art.zeichen.length());
        return new Zeile(
                art,
                art == Art.TABELLE
                        ? Arrays.stream(inhalt.split("\\|")).map(String::strip).toList()
                        : List.of(inhalt.strip()));
    }

    String text() {
        return zellen.stream().filter(zelle -> !zelle.isEmpty()).collect(Collectors.joining("  "));
    }
}
