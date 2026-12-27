package io.github.damaurer.wuehlmaus.assistent;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Der Auftrag, sich etwas zu merken, etwa „Merke dir: Der Fahrzeugbrief liegt im Tresor.“ Wie bei {@link Umbenennung}
 * sind das feste Regeln und kein LLM. Der Text der Notiz ist genau das, was die Person geschrieben hat.
 *
 * @param fuer was hinter „für“ steht, etwa ein Name oder „uns“. Fehlt meistens
 * @param text leer, wenn die Person nicht sagt, was
 */
record Notizauftrag(@Nullable String fuer, String text) {

    private static final String BITTE =
            "(?:(?:hallo|bitte|kannst du|könntest du|würdest du|ich möchte|ich will|und)" + "(?: bitte)?[ ,]+)*";

    private static final String MERKE = "(?:merke? dir|notiere?(?: dir)?|schreibe? (?:dir )?auf"
            + "|dir (?:(?:das|dies|es|etwas) )?(?:bitte )?(?:merken|notieren|aufschreiben))(?: bitte| mal)*";

    /** Hinter dem Doppelpunkt ist alles Text der Notiz. */
    private static final Pattern MIT_DOPPELPUNKT = muster(BITTE
            + "(?:" + MERKE + "|(?:mache? |schreibe? |lege? )?(?:mir |dir )?(?:eine |ne )?(?:neue )?notiz(?: an)?)"
            + "(?: für (?<fuer>[^:\\n]{1,60}?))?\\s*:\\s*(?<text>.*)");

    private static final Pattern MIT_DASS =
            muster(BITTE + MERKE + "(?: für (?<fuer>[^:,\\n]{1,60}?))?[ ,]+dass\\s+(?<text>.+)");

    /** „Notiere Zählerstand Strom 48211“ */
    private static final Pattern OHNE_ZEICHEN =
            muster(BITTE + "(?:merke? dir|notiere?(?: dir)?)(?<fuer>)[ ,]+(?<text>.+)");

    private static final Pattern OHNE_TEXT =
            muster(BITTE + MERKE + "(?: (?:das|dies|es|etwas|was))?(?<fuer>)(?<text>)[.!?]*");

    /** @return {@code null}, wenn die Nachricht etwas anderes will */
    static @Nullable Notizauftrag aus(String nachricht) {
        for (Pattern muster : List.of(OHNE_TEXT, MIT_DOPPELPUNKT, MIT_DASS, OHNE_ZEICHEN)) {
            Matcher treffer = muster.matcher(nachricht.strip());
            if (treffer.matches()) {
                String fuer = treffer.group("fuer");
                return new Notizauftrag(
                        fuer == null || fuer.isBlank() ? null : fuer.strip(),
                        gross(treffer.group("text").strip()));
            }
        }
        return null;
    }

    /** Gehört „für …“ zu keiner Person, ist es Teil der Notiz: „Merke dir für den Urlaub: Pässe verlängern“. */
    String samtFuer() {
        return fuer == null ? text : "Für " + fuer + ": " + text;
    }

    private static String gross(String text) {
        return text.isEmpty() ? text : text.substring(0, 1).toUpperCase(Locale.GERMAN) + text.substring(1);
    }

    private static Pattern muster(String text) {
        return Pattern.compile(text, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.DOTALL);
    }
}
