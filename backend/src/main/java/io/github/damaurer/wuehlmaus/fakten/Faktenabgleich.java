package io.github.damaurer.wuehlmaus.fakten;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Findet gespeicherte Werte in einem Text: Fakten aus Dokumenten, die die Person sehen darf, und ihre eigenen Angaben.
 * In welcher Schreibweise sie dastehen, ist egal.
 */
@Component
public class Faktenabgleich {

    /** @param ende nicht mehr dabei */
    public record Stelle(int anfang, int ende) {}

    /** So viele Wörter hat ein gespeicherter Wert höchstens. Eine IBAN in Vierergruppen hat sechs. */
    private static final int WOERTER_HOECHSTENS = 9;

    /** Kürzeres wie „10“ steht überall. */
    private static final int ZEICHEN_MINDESTENS = 3;

    private static final Pattern WORT = Pattern.compile("[^\\s,;()„“\"?!]+");
    private static final Pattern NUR_JAHR = Pattern.compile("(?:19|20)\\d{2}");
    private static final Pattern NUR_TAG = Pattern.compile("\\d+[./-].*\\d");
    private static final Pattern STRASSE = Pattern.compile("^\\s*(\\p{L}[^\\d,\\n]{2,60}?)\\s+\\d");

    private final JdbcClient jdbc;

    Faktenabgleich(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<Stelle> finde(UUID ich, String text) {
        Map<String, List<Stelle>> moegliche = moegliche(text);
        List<Stelle> ergebnis = new ArrayList<>();
        if (!moegliche.isEmpty()) {
            // Eine berichtigte Nummer zählt so wie eine verlesene, denn vielleicht ist die Berichtigung falsch.
            jdbc.sql("""
                            select vergleichswert from fakt
                             where art in ('iban', 'steuer_id', 'steuernummer', 'nummer', 'betrag', 'frist', 'datum',
                                           'bescheiddatum', 'anschrift', 'geburtsdatum', 'sonstiges')
                               and vergleichswert = any (:werte)
                            union select vergleichswert from faktpruefung where vergleichswert = any (:werte)
                            union select vergleichswert from stammdatum
                                   where person_id = :ich and vergleichswert = any (:werte)
                            """)
                    .param("ich", ich)
                    .param("werte", moegliche.keySet().toArray(String[]::new))
                    .query(String.class)
                    .list()
                    .forEach(wert -> ergebnis.addAll(moegliche.get(wert)));
        }
        ergebnis.addAll(strassen(ich, text));
        return ergebnis;
    }

    /** Jede Folge von Wörtern mit einer Ziffer darin, in den Formen, in denen Werte gespeichert sind. */
    private static Map<String, List<Stelle>> moegliche(String text) {
        List<MatchResult> woerter = WORT.matcher(text).results().toList();
        Map<String, List<Stelle>> ergebnis = new HashMap<>();
        for (int von = 0; von < woerter.size(); von++) {
            for (int bis = von; bis < Math.min(woerter.size(), von + WOERTER_HOECHSTENS); bis++) {
                Stelle stelle =
                        new Stelle(woerter.get(von).start(), woerter.get(bis).end());
                String wert = text.substring(stelle.anfang(), stelle.ende());
                for (String form : formen(wert)) {
                    ergebnis.computeIfAbsent(form, f -> new ArrayList<>()).add(stelle);
                }
            }
        }
        return ergebnis;
    }

    private static Set<String> formen(String wert) {
        Set<String> formen = new HashSet<>();
        if (wert.chars().noneMatch(Character::isDigit)) {
            return formen;
        }
        String zeichen = Werte.zeichen(wert);
        if (zeichen.length() >= ZEICHEN_MINDESTENS && !NUR_JAHR.matcher(zeichen).matches()) {
            formen.add(zeichen);
            formen.add(Werte.anschrift(wert));
        }
        Werte.betrag(wert).ifPresent(formen::add);
        // Ein Monat allein verrät nichts.
        if (NUR_TAG.matcher(wert).matches()) {
            Werte.datum(wert).ifPresent(formen::add);
        }
        return formen;
    }

    /** Die eigene Straße verrät auch ohne Hausnummer, wo jemand wohnt. */
    private List<Stelle> strassen(UUID ich, String text) {
        Set<String> strassen = new HashSet<>();
        jdbc.sql("""
                        select wert from fakt where art = 'anschrift'
                        union select wert from stammdatum where person_id = ? and art = 'anschrift'
                        """).param(ich).query(String.class).list().forEach(anschrift -> {
            Matcher strasse = STRASSE.matcher(anschrift);
            if (strasse.find()) {
                strassen.add(strasse.group(1));
            }
        });
        return strassen.stream()
                .flatMap(strasse -> Pattern.compile("(?iu)(?<![\\p{L}\\d])"
                                + Pattern.quote(strasse.replaceFirst("(?iu)(?:straße|strasse|str\\.?)$", ""))
                                + (strasse.matches("(?iu).*(?:straße|strasse|str\\.?)")
                                        ? "(?:straße|strasse|str(?:\\.|(?!\\p{L})))"
                                        : "(?!\\p{L})"))
                        .matcher(text)
                        .results())
                .map(treffer -> new Stelle(treffer.start(), treffer.end()))
                .toList();
    }
}
