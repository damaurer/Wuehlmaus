package io.github.damaurer.wuehlmaus.formulare;

import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Feldart;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Formularfeld;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Ein Formular aus einem Text, in dem die Felder als {@code {Beschriftung=ANGABE}} oder {@code {Beschriftung}} stehen.
 *
 * @param angaben was dabeistand, ohne die Felder ohne Angabe
 */
record Messformular(List<Formularfeld> felder, String text, Map<Integer, Formularangabe> angaben) {

    private static final Pattern FELD = Pattern.compile("\\{([^=}]*)(?:=([A-Z_]*))?}");

    static Messformular aus(String formular) {
        List<Formularfeld> felder = new ArrayList<>();
        Map<Integer, Formularangabe> angaben = new HashMap<>();
        StringBuilder text = new StringBuilder();
        Matcher feld = FELD.matcher(formular);
        while (feld.find()) {
            int nr = felder.size() + 1;
            String beschriftung = feld.group(1);
            felder.add(new Formularfeld(nr, 1, Feldart.TEXT, beschriftung, null, null, List.of(), false, null));
            if (feld.group(2) != null && !feld.group(2).isEmpty()) {
                angaben.put(nr, Formularangabe.valueOf(feld.group(2)));
            }
            feld.appendReplacement(
                    text,
                    Matcher.quoteReplacement(
                            beschriftung.isEmpty() ? "[Feld " + nr + "]" : "[Feld " + nr + ": " + beschriftung + "]"));
        }
        feld.appendTail(text);
        return new Messformular(felder, text.toString(), angaben);
    }
}
