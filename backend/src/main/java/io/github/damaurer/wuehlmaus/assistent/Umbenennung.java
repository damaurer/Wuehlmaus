package io.github.damaurer.wuehlmaus.assistent;

import java.text.Normalizer;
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

    private static final String AUF = "[„“”\"»«‚‘']";
    private static final String ZITAT = AUF + "[^„“”\"»«]+" + AUF;

    /** „Wie kann ich ein Dokument umbenennen?“ ist eine Frage. */
    private static final String ANFANG = "^(?!(?:wie|wo|wann|was|warum|wer|welche\\w*|kann (?:ich|man)|darf|muss)\\b)"
            + "(?:(?:hallo|bitte|kannst du|könntest du|würdest du|ich möchte)[ ,]+)*";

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

    private static final Pattern NUMMER = Pattern.compile(
            "(?:(?:das|dem|des) )?(?:dokuments?|nr\\.?|nummer|#)(?:[ #]*(?:nr\\.?|nummer))?[ #]*(\\d{1,15})",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern VORIGES = Pattern.compile(
            "es|sie|ihn|das|dies|(?:das|dieses|dem|diesem|des|diesen|dieser|dies|den|die) (?:dokuments?|datei)",
            Pattern.CASE_INSENSITIVE);

    /** Davor steht nichts vom Titel. */
    private static final Pattern BEGLEITER = Pattern.compile(
            "^(?:(?:das|die|den|dem|der|des|mein\\w{0,2}|unser\\w{0,2}|dokument|datei|mit dem titel) )+",
            Pattern.CASE_INSENSITIVE);

    /** @return {@code null}, wenn die Nachricht etwas anderes will */
    static @Nullable Umbenennung aus(String nachricht) {
        String text = Normalizer.normalize(nachricht, Normalizer.Form.NFC)
                .replaceAll("\\s+", " ")
                .replaceAll("[ .!?]+$", "")
                .strip();
        for (Pattern muster : MIT_TITEL) {
            Matcher treffer = muster.matcher(text);
            if (treffer.matches()) {
                return zu(treffer.group("ziel"), ohneZitat(treffer.group("neu")));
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
        if (ziel == null || VORIGES.matcher(ziel).matches()) {
            return new Umbenennung(null, null, neu);
        }
        Matcher nummer = NUMMER.matcher(ziel);
        if (nummer.matches()) {
            return new Umbenennung(Long.valueOf(nummer.group(1)), null, neu);
        }
        return new Umbenennung(null, ohneZitat(BEGLEITER.matcher(ziel).replaceFirst("")), neu);
    }

    private static String ohneZitat(String text) {
        return text.matches(ZITAT) ? text.substring(1, text.length() - 1).strip() : text;
    }

    private static Pattern muster(String text) {
        return Pattern.compile(ANFANG + text + "$", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }
}
