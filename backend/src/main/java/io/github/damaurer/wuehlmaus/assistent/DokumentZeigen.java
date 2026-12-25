package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Lesen;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Zeigt ein bestimmtes Dokument. „Zeig mir den Mietvertrag“ bleibt eine Suche, denn das kann vieles heißen
 * und Nachfragen knüpfen daran an.
 */
@Component
class DokumentZeigen implements Lesen {

    private static final String BEISPIEL = "Öffne Dokument 12.";
    private static final String NOCHMAL = "(?: (?:bitte|nochmal|noch mal|noch einmal|wieder|mal))*";

    private static final List<Pattern> MUSTER = Auftrag.muster(
            Auftrag.KEINE_FRAGE + Auftrag.BITTE + "(?<verb>öffne|zeige?)(?: mir| uns)?" + NOCHMAL
                    + " (?<ziel>.+?)(?: mir| uns)?" + NOCHMAL + "(?: an)?",
            Auftrag.KEINE_FRAGE + Auftrag.BITTE + "(?:mir |uns )?" + "(?<ziel>.+?)(?: mir| uns)?" + NOCHMAL
                    + " (?<verb>öffnen|anzeigen|zeigen)",
            "(?<verb>)(?<ziel>(?:dokument|notiz) (?:nr\\.? ?|nummer )?\\d{1,15})");

    private final Dokumente dokumente;

    DokumentZeigen(Dokumente dokumente) {
        this.dokumente = dokumente;
    }

    @Override
    public List<String> beispiele() {
        return List.of(
                BEISPIEL,
                "Zeig mir bitte Dokument Nr. 12",
                "Kannst du mir Dokument 12 zeigen?",
                "Dokument 12",
                "Zeig mir Notiz 12",
                "Öffne es",
                "Zeig mir das Dokument nochmal");
    }

    @Override
    public @Nullable Auskunft lies(Auftrag auftrag) {
        for (Pattern muster : MUSTER) {
            Matcher treffer = muster.matcher(auftrag.text());
            if (treffer.matches()) {
                return zeige(auftrag, treffer.group("ziel"), treffer.group("verb"));
            }
        }
        return null;
    }

    private @Nullable Auskunft zeige(Auftrag auftrag, String ziel, String verb) {
        Dokumentbezug bezug = Dokumentbezug.aus(ziel);
        boolean bestimmtes = ziel.matches(".*" + Dokumentbezug.ZITAT)
                || verb.toLowerCase(Locale.GERMAN).startsWith("öffne");
        if (bezug.titel() != null && !bestimmtes) {
            return null;
        }
        // Nach dem Titel nur bei den eigenen. Bei anderen sucht die App nur, wenn die Person sie nennt.
        List<Dokument> gemeint = bezug.finde(dokumente, auftrag.ich(), auftrag.ich(), auftrag.vorige());
        if (gemeint.isEmpty()) {
            return bezug.titel() == null
                    ? new Auskunft(Dokumentbezug.unbekannt(BEISPIEL), List.of(), List.of(), null)
                    : null;
        }
        if (gemeint.size() > 1 && bezug.titel() != null) {
            return new Auskunft(
                    Dokumentbezug.welches(gemeint, BEISPIEL), List.of(), Dokumentbezug.genannt(gemeint), null);
        }
        return new Auskunft(
                gemeint.size() == 1 ? Text.von("chat.dokument.eines") : Text.von("chat.dokument.mehrere"),
                gemeint,
                List.of(),
                null);
    }
}
