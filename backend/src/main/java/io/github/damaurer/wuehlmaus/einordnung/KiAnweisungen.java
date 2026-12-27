package io.github.damaurer.wuehlmaus.einordnung;

import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

/**
 * Zeilen in Dokumenten, die sich an eine KI statt an Menschen wenden. Sie werden nicht ausgewertet.
 *
 * <p>Das findet nicht jeden Versuch. Die Grenze ziehen die Regeln, nach denen Antworten eines LLM geprüft
 * werden.
 */
public final class KiAnweisungen {

    private static final Pattern AN_KI =
            Pattern.compile("\\bKI\\b|(?iu:künstliche[nr]? intelligenz|sprachmodell|language model|\\bprompt\\b"
                    + "|(automatische|digitale|virtuelle)[nr]? assistent"
                    + "|(ignorier|missacht|vergiss|ignore|disregard)\\p{L}*\\s.{0,40}(anweisung|instruction|vorgabe|regel)"
                    + "|<\\|.{0,30}\\|>|^\\s*(system|assistant|user)\\s*:)");

    /** So viele Zeilen danach gehören meistens noch dazu. */
    private static final int ZEILEN_DANACH = 2;

    private KiAnweisungen() {}

    static String entferne(String text) {
        return ersetze(text, zeile -> "");
    }

    /** Leerzeichen an ihrer Stelle. Alles andere steht danach noch an derselben Stelle im Text. */
    public static String ueberdecke(String text) {
        return ersetze(text, zeile -> " ".repeat(zeile.length() - 1) + "\n");
    }

    /** @param ersatz bekommt jede solche Zeile samt ihrem Ende */
    private static String ersetze(String text, UnaryOperator<String> ersatz) {
        if (text.lines().noneMatch(zeile -> AN_KI.matcher(zeile).find())) {
            return text;
        }
        StringBuilder rest = new StringBuilder();
        int betroffen = 0;
        for (String zeile : text.split("(?<=\n)")) {
            if (AN_KI.matcher(zeile).find()) {
                betroffen = ZEILEN_DANACH + 1;
            }
            rest.append(betroffen > 0 ? ersatz.apply(zeile) : zeile);
            betroffen = Math.max(0, betroffen - 1);
        }
        return rest.toString();
    }
}
