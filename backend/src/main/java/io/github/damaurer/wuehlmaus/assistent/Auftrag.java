package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Nachricht;
import java.text.Normalizer;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * Was eine {@link Chatfunktion} zu sehen bekommt. Text aus Dokumenten ist nicht dabei.
 *
 * @param text die Nachricht der Person in einer Zeile, ohne Satzzeichen am Ende
 * @param vorige die letzte Antwort im Gespräch, fehlt am Anfang. Ihre Karten sagen, worauf sich „es“ bezieht,
 *     ihr Text darf nie einen Auftrag ergeben
 */
record Auftrag(UUID ich, String text, @Nullable Nachricht vorige) {

    /** „Wie kann ich ein Dokument umbenennen?“ ist eine Frage. */
    static final String KEINE_FRAGE =
            "(?!(?:wie|wo|wann|was|warum|wer|welche\\w*|kann (?:ich|man)|darf|muss|soll\\w*|ist|sind)\\b)";

    /** So beginnt eine Bitte, oft fehlt das. */
    static final String BITTE =
            "(?:(?:hallo|bitte|kannst du|könntest du|würdest du|ich möchte|ich will)(?: bitte)?[ ,]+)*";

    static Auftrag aus(UUID ich, String nachricht, @Nullable Nachricht vorige) {
        return new Auftrag(ich, einzeilig(nachricht), vorige);
    }

    static String einzeilig(String nachricht) {
        return Normalizer.normalize(nachricht, Normalizer.Form.NFC)
                .replaceAll("\\s+", " ")
                .replaceAll("[ .!?]+$", "")
                .strip();
    }

    /** Für ganze Nachrichten. Groß- und Kleinschreibung ist egal. */
    static List<Pattern> muster(String... ausdruecke) {
        return Stream.of(ausdruecke)
                .map(text -> Pattern.compile("^" + text + "$", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE))
                .toList();
    }

    boolean passtZu(List<Pattern> muster) {
        return muster.stream().anyMatch(m -> m.matcher(text).matches());
    }
}
