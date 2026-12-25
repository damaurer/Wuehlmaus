package io.github.damaurer.wuehlmaus.fakten;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Findet mit festen Mustern das Datum eines Steuerbescheids, gegen den binnen eines Monats ein Einspruch möglich ist.
 * Bei allem anderen findet es nichts: Gegen den Bescheid einer Gemeinde hilft meist ein Widerspruch, und dafür gelten
 * andere Regeln.
 */
final class Bescheiddatum {

    private static final Pattern BEHOERDE = muster("finanzamt|hauptzollamt|familienkasse|bundeszentralamt für steuern");
    private static final Pattern BESCHEID = muster("bescheid(?!en\\p{L})");

    /** Die Belehrung am Ende. Fehlt sie, läuft die Frist ein Jahr, und die App rechnet lieber nichts aus. */
    private static final Pattern BELEHRUNG = muster("einspruch.{0,400}?(?<!\\p{L})(?:einen|eines|1) monat"
            + "|(?<!\\p{L})(?:einen|eines|1) monats?(?!\\p{L}).{0,80}einspruch");

    /** Dagegen hilft nur eine Klage, oder die Frist beträgt zwei Wochen. */
    private static final Pattern ANDERES = muster("einspruchsentscheidung|bußgeldbescheid");

    private static final String TAG = "(?<tag>\\d{1,2}\\.\\s?(?:\\d{1,2}\\.\\s?|\\p{L}{3,9}\\.?\\s)\\d{4})(?!\\d)";

    /** Das Sicherste zuerst. Sobald eines etwas findet, zählen die weiteren nicht. */
    private static final List<Pattern> STELLEN = List.of(
            // „Musterhausen, 14. August 2025“ oder „Datum: 14.08.2025“
            zeilen(
                    "(?:\\p{L}[\\p{L}.()/ -]{1,40},[ \\t]*(?:den[ \\t]+)?|(?<!\\p{L})(?:bescheid)?datum(?: des bescheid\\p{L}*)?"
                            + "[ \\t]*:?\\s{1,20})" + TAG + "[ \\t]*$"),
            // „Bescheid für 2024 über Einkommensteuer vom 14.08.2025“, aber nicht „ändert den Bescheid vom …“
            zeilen("^[ \\t]*\\p{L}*bescheid(?: (?:für|über)[^\\n]{0,100})?[ \\t]+vom[ \\t]+" + TAG),
            zeilen("^[ \\t]*" + TAG + "[ \\t]*$"));

    /** Weiter auseinander liegen zwei Lesarten nicht. Was viel älter ist, ist etwa ein Geburtstag. */
    private static final int MONATE_AUSEINANDER = 6;

    private Bescheiddatum() {}

    /** Mehrere, wenn nicht feststeht, welcher Tag es ist. */
    static List<Fakt> in(List<Seite> seiten) {
        if (seiten.isEmpty()) {
            return List.of();
        }
        Seite erste = seiten.getFirst();
        String anfang = erste.lesbar();
        String alles = seiten.stream().map(Seite::lesbar).collect(Collectors.joining("\n"));
        if (!BESCHEID.matcher(anfang).find()
                || !BEHOERDE.matcher(anfang).find()
                || ANDERES.matcher(anfang).find()
                || !BELEHRUNG.matcher(alles).find()) {
            return List.of();
        }
        return STELLEN.stream()
                .map(stelle -> tage(erste.nr(), anfang, stelle))
                .filter(tage -> !tage.isEmpty())
                .findFirst()
                .orElse(List.of());
    }

    private static List<Fakt> tage(int seite, String text, Pattern stelle) {
        Map<LocalDate, Fakt> tage = new LinkedHashMap<>();
        stelle.matcher(text).results().forEach(treffer -> {
            String wert = treffer.group("tag");
            Werte.datum(wert)
                    .filter(tag -> tag.length() == 10)
                    .ifPresent(tag -> tage.putIfAbsent(
                            LocalDate.parse(tag),
                            new Fakt(
                                    seite,
                                    treffer.start("tag"),
                                    treffer.end("tag"),
                                    Faktart.BESCHEIDDATUM,
                                    null,
                                    wert,
                                    tag,
                                    null,
                                    null)));
        });
        LocalDate letzter = tage.keySet().stream().max(LocalDate::compareTo).orElse(LocalDate.MIN);
        return tage.entrySet().stream()
                .filter(tag -> !tag.getKey().plusMonths(MONATE_AUSEINANDER).isBefore(letzter))
                .map(Map.Entry::getValue)
                .toList();
    }

    private static Pattern muster(String ausdruck) {
        return Pattern.compile(ausdruck, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.DOTALL);
    }

    private static Pattern zeilen(String ausdruck) {
        return Pattern.compile(ausdruck, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.MULTILINE);
    }
}
