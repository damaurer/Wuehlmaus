package io.github.damaurer.wuehlmaus.assistent;

import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Nimmt offensichtliche Passwörter aus einer Nachricht, bevor sie gespeichert wird oder das LLM erreicht.
 *
 * <p>Sicher erkennen lassen sie sich nicht. Im Zweifel bleibt der Text stehen, damit normale Fragen wie
 * „Wo steht das Passwort für den Router?“ heil bleiben.
 */
final class Passwortfilter {

    static final String ERSATZ = "[Passwort entfernt]";

    /** Steht während der Suche für ein entferntes Passwort, damit kein Muster den Ersatz selbst findet. */
    private static final String MARKE = "\uE000";

    private static final int ART = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;

    /** Wörter, nach denen ein Passwort stehen kann, auch in Zusammensetzungen wie „WLAN-Passwort“. */
    private static final String WORT =
            "(?<![\\p{L}\\d])[\\p{L}\\d-]*(?:passw(?:ort|ord|örter)|kennwort|passphrase|zugangscode|(?:wlan|netzwerk|wifi)-?(?:schlüssel|key))s?(?![\\p{L}\\d])";

    /** Dazwischen darf noch stehen, wofür es gilt: „Passwort für den Router: …“. */
    private static final String WOFUER = "[^\\n.!?:=]{0,60}?";

    private static final String GLEICH = "(" + WORT + WOFUER + "(?:[:=]|\\blaute[tn]:?)\\s*)";

    /** Kommt nach dem Doppelpunkt oder „lautet“ nur ein Wort, ist es das Passwort. Sonst muss es so aussehen. */
    private static final Pattern NUR_EIN_WORT = Pattern.compile(GLEICH + "(\\S+)(?=\\s*(?:[,;]\\s|\\n|$))", ART);

    private static final Pattern GENANNT = Pattern.compile(GLEICH + "(\\S+)", ART);

    private static final Pattern IST =
            Pattern.compile("(" + WORT + WOFUER + "\\s(?:ist|heißt|heisst|war|is|auf)\\s+)(\\S+)", ART);

    private static final Pattern DIREKT = Pattern.compile("(" + WORT + "\\s+)(\\S+)", ART);

    private static final Pattern IN_ANFUEHRUNG =
            Pattern.compile("(" + WORT + WOFUER + "(?:[:=]|\\s)\\s*)([\"„“‚'»][^\"“”‘'«\\n]{3,100}[\"“”‘'«])", ART);

    private static final Pattern PIN = Pattern.compile(
            "((?<![\\p{L}\\d])[\\p{L}\\d-]*(?:PIN|Pin|PUK|TAN)(?:-(?:Nummer|Code))?(?![\\p{L}\\d])(?:\\s+|" + WOFUER
                    + "(?:[:=]|\\s(?:ist|lautet|war):?)\\s*))(\\d(?:[ ]?\\d){2,7})(?![\\d.,/]*\\d)");

    /** Name und Passwort in einer Adresse und Schlüssel, die an ihrem Anfang zu erkennen sind. */
    private static final Pattern IN_ADRESSE =
            Pattern.compile("(\\b[a-z][a-z0-9+.-]*://[^\\s/:@]+:)([^\\s/@]+)(?=@)", ART);

    private static final Pattern SCHLUESSEL =
            Pattern.compile("()(\\b(?:sk-|gh[pousr]_|github_pat_|glpat-|xox[abprs]-|AKIA)[A-Za-z0-9_-]{12,}"
                    + "|-----BEGIN [A-Z ]*PRIVATE KEY-----[\\s\\S]*?(?:-----END [A-Z ]*PRIVATE KEY-----|$))");

    private Passwortfilter() {}

    static String bereinige(String text) {
        String ergebnis = ersetze(SCHLUESSEL, text.replace(MARKE, ""), fund -> true);
        ergebnis = ersetze(IN_ADRESSE, ergebnis, fund -> true);
        ergebnis = ersetze(IN_ANFUEHRUNG, ergebnis, fund -> true);
        ergebnis = ersetze(NUR_EIN_WORT, ergebnis, fund -> true);
        ergebnis = ersetze(GENANNT, ergebnis, fund -> auffaellig(fund.group(2), 4));
        ergebnis = ersetze(IST, ergebnis, fund -> auffaellig(fund.group(2), 4));
        ergebnis = ersetze(DIREKT, ergebnis, fund -> auffaellig(fund.group(2), 6) && !nurZiffern(fund.group(2)));
        return ersetze(PIN, ergebnis, fund -> true).replace(MARKE, ERSATZ);
    }

    private interface Pruefung {
        boolean trifftZu(MatchResult fund);
    }

    /** Zum Suchen in Dokumenten, dort steht die Ersetzung nirgends. */
    static String ohneErsatz(String bereinigt) {
        return bereinigt.replace(ERSATZ, " ");
    }

    private static String ersetze(Pattern muster, String text, Pruefung pruefung) {
        return muster.matcher(text)
                .replaceAll(fund -> Matcher.quoteReplacement(
                        // Was schon ersetzt ist, bleibt.
                        !fund.group(2).contains(MARKE) && pruefung.trifftZu(fund)
                                ? fund.group(1) + MARKE
                                : fund.group()));
    }

    /** Sieht nicht wie ein gewöhnliches Wort aus: Ziffern, Sonderzeichen oder Großbuchstaben mittendrin. */
    private static boolean auffaellig(String wort, int mindestens) {
        String kern = wort.replaceFirst("[.,;:!?)]+$", "");
        return kern.length() >= mindestens
                && Pattern.compile("\\d|[^\\p{L}\\d-]|\\p{Ll}\\p{Lu}")
                        .matcher(kern)
                        .find();
    }

    private static boolean nurZiffern(String wort) {
        return wort.matches("[\\d.,;:!?/-]+");
    }
}
