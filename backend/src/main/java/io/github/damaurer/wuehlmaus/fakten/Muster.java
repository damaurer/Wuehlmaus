package io.github.damaurer.wuehlmaus.fakten;

import io.github.damaurer.wuehlmaus.fakten.Fakt.Art;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Findet IBAN, Steuer-Identifikationsnummern und Steuernummern an ihrer Form, ganz ohne LLM. */
final class Muster {

    private static final Pattern IBAN_ANFANG = Pattern.compile("(?<![\\p{L}\\d])[A-Z]{2}\\d{2}(?=\\s?[A-Z0-9])");

    private static final Pattern STEUER_ID = Pattern.compile(
            "(?<![\\p{L}\\d/.,-]|\\d )" + "(?:\\d{2} \\d{3} \\d{3} \\d{3}|\\d{11})(?![\\p{L}\\d]|[/.,-]\\d| \\d)");

    private static final Pattern STEUER_ID_WORT =
            Pattern.compile("(?iu)(?<!umsatz|umsatzsteuer.{0,3}|wirtschafts.{0,3}|ust.{0,3})"
                    + "(identifikations(nummer|nr)|steuer-?\\s?id|\\bid-?\\s?nr|idnr)");

    /** Vom Wort bis zur Nummer, auch wenn sie in einer Tabelle darunter steht. */
    private static final int WORT_DAVOR = 80;

    private static final Pattern STEUERNUMMER = Pattern.compile(
            "(?iu)(?<![\\p{L}-])(?:steuer(?:nummer|-?\\s?nr\\.?)|st\\.?-?\\s?nr\\.?)(?![\\p{L}])[^\\d\\n]{0,30}\\n?\\s{0,10}"
                    + "(\\d{2,3}\\s?/\\s?\\d{3,4}\\s?/\\s?\\d{4,5}|\\d{3} \\d{4} \\d{4}|\\d{10,11}|\\d{13})(?![\\p{L}\\d]|[/.,-]\\d)");

    private Muster() {}

    static List<Fakt> in(int seite, String text) {
        List<Fakt> ergebnis = new ArrayList<>();
        Matcher iban = IBAN_ANFANG.matcher(text);
        while (iban.find()) {
            int ende = ibanEnde(text, iban.start());
            if (ende > 0) {
                ergebnis.add(fakt(seite, text, Art.IBAN, iban.start(), ende));
            }
        }
        STEUER_ID
                .matcher(text)
                .results()
                .map(treffer -> fakt(seite, text, Art.STEUER_ID, treffer.start(), treffer.end()))
                // Ohne das Wort davor sind auch andere Nummern so lang.
                .filter(id -> id.pruefzifferStimmt() && id.wert().contains(" ")
                        || STEUER_ID_WORT
                                .matcher(text.substring(Math.max(0, id.anfang() - WORT_DAVOR), id.anfang()))
                                .find())
                .forEach(ergebnis::add);
        STEUERNUMMER
                .matcher(text)
                .results()
                .map(treffer -> fakt(seite, text, Art.STEUERNUMMER, treffer.start(1), treffer.end(1)))
                .filter(nummer -> ergebnis.stream().noneMatch(id -> id.anfang() == nummer.anfang()))
                .toList()
                .forEach(ergebnis::add);
        return ergebnis;
    }

    /** Zählt so viele Zeichen ab, wie das Land vorschreibt, einzelne Leerzeichen und Zeilenenden nicht. */
    private static int ibanEnde(String text, int anfang) {
        int fehlend = Pruefziffern.IBAN_LAENGEN.getOrDefault(text.substring(anfang, anfang + 2), 0);
        int stelle = anfang;
        while (fehlend > 0 && stelle < text.length()) {
            char zeichen = text.charAt(stelle);
            if (zeichen >= '0' && zeichen <= '9' || zeichen >= 'A' && zeichen <= 'Z') {
                fehlend--;
            } else if (!Character.isWhitespace(zeichen) || Character.isWhitespace(text.charAt(stelle - 1))) {
                return -1;
            }
            stelle++;
        }
        boolean zuEnde = stelle == text.length() || !Character.isLetterOrDigit(text.charAt(stelle));
        return stelle > anfang && fehlend == 0 && zuEnde ? stelle : -1;
    }

    private static Fakt fakt(int seite, String text, Art art, int anfang, int ende) {
        String wert = text.substring(anfang, ende);
        return new Fakt(seite, anfang, ende, art, null, wert, Werte.zeichen(wert), null, null);
    }

    static List<Fakt> in(List<Seite> seiten) {
        return seiten.stream()
                .flatMap(seite -> in(seite.nr(), seite.lesbar()).stream())
                .toList();
    }
}
