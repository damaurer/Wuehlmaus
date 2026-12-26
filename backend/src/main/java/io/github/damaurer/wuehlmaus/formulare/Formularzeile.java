package io.github.damaurer.wuehlmaus.formulare;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Eine Zeile aus dem Text eines Formulars, siehe {@code Formularinhalt}.
 *
 * @param felder die mit einer Marke
 * @param rest was hinter dem letzten steht, ohne Felder die ganze Zeile
 */
record Formularzeile(String text, List<Marke> felder, String rest) {

    /** @param davor was zwischen dem vorigen Feld und diesem steht */
    record Marke(int nr, String davor) {}

    private static final Pattern MARKE = Pattern.compile("\\[Feld (\\d{1,4})[^\\]]*]");

    static List<Formularzeile> aus(String text) {
        return text.lines().map(Formularzeile::lies).toList();
    }

    private static Formularzeile lies(String zeile) {
        List<Marke> felder = new ArrayList<>();
        Matcher marke = MARKE.matcher(zeile);
        int ende = 0;
        while (marke.find()) {
            felder.add(new Marke(
                    Integer.parseInt(marke.group(1)),
                    zeile.substring(ende, marke.start()).strip()));
            ende = marke.end();
        }
        return new Formularzeile(zeile, felder, zeile.substring(ende).strip());
    }
}
