package io.github.damaurer.wuehlmaus.assistent;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * Der Auftrag, einem Dokument einen neuen Titel zu geben, etwa „Benenne Dokument 12 in Mietvertrag um“.
 *
 * <p>Das sind feste Regeln und bewusst kein LLM: Der Auftrag stammt damit sicher aus der Nachricht der
 * Person und nie aus dem Text eines Dokuments. Im Zweifel ist eine Nachricht kein Auftrag.
 *
 * @param nummer des Dokuments, wenn sie genannt ist
 * @param bisher Wörter aus dem jetzigen Titel. Fehlen sie und die Nummer, ist das Dokument aus der vorigen
 *     Antwort gemeint
 * @param neu fehlt, wenn er nicht genannt ist
 */
record Umbenennung(
        @Nullable Long nummer,
        @Nullable String bisher,
        @Nullable String neu) {

    private static final String ZITAT = Dokumentbezug.ZITAT;

    private static final String ANFANG = "^" + Auftrag.KEINE_FRAGE + Auftrag.BITTE;

    private static final String ZIEL = "(?<ziel>" + ZITAT + "|.+?)(?: bitte)?";

    private static final List<Pattern> MIT_TITEL = Stream.of(ZITAT, ".+?")
            .map(neu -> "(?<neu>" + neu + ")")
            .flatMap(neu -> Stream.of(
                    "(?:be)?nenne " + ZIEL + " (?:in|zu|als) " + neu + " um",
                    "(?:be)?nenne " + ZIEL + " um (?:in|zu|als) " + neu,
                    ZIEL + " (?:in|zu|als) " + neu + " umbenennen",
                    "ändere (?:bitte )?(?:den )?titel(?: (?:von|vom|des|der|für) " + ZIEL + ")? (?:auf|in|zu) " + neu,
                    "(?:den )?titel(?: (?:von|vom|des|der|für) " + ZIEL + ")? (?:auf|in|zu) " + neu + " ändern"))
            .map(Umbenennung::muster)
            .toList();

    private static final List<Pattern> OHNE_TITEL = Stream.of("(?:be)?nenne " + ZIEL + " um", ZIEL + " umbenennen")
            .map(Umbenennung::muster)
            .toList();

    /** @return {@code null}, wenn die Nachricht etwas anderes will */
    static @Nullable Umbenennung aus(String nachricht) {
        String text = Auftrag.einzeilig(nachricht);
        for (Pattern muster : MIT_TITEL) {
            Matcher treffer = muster.matcher(text);
            if (treffer.matches()) {
                return zu(treffer.group("ziel"), Dokumentbezug.ohneZitat(treffer.group("neu")));
            }
        }
        for (Pattern muster : OHNE_TITEL) {
            Matcher treffer = muster.matcher(text);
            if (treffer.matches()) {
                return zu(treffer.group("ziel"), null);
            }
        }
        return null;
    }

    private static Umbenennung zu(@Nullable String ziel, @Nullable String neu) {
        Dokumentbezug bezug = Dokumentbezug.aus(ziel);
        return new Umbenennung(bezug.nummer(), bezug.titel(), neu);
    }

    private static Pattern muster(String text) {
        return Pattern.compile(ANFANG + text + "$", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }
}
