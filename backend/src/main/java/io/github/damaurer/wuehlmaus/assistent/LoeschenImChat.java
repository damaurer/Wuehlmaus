package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Loeschaktion;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Legt ein Dokument in den Papierkorb. Die Person muss es genau nennen, mit Nummer oder Titel in Anführungszeichen, oder
 * das aus der vorigen Antwort meinen. Bei Notizen mit diesem Wort hilft {@link NotizBearbeiten}.
 */
@Component
class LoeschenImChat implements Chatfunktion.Aendern {

    private static final String BEISPIEL = "Lösche Dokument 12.";

    private static final String WELCHES = "(?<welches>(?:(?:das|dieses|mein|unser) )?dokument"
            + " (?:nr\\.? ?|nummer |#)?\\d{1,15}|(?:(?:das|mein|unser) )?(?:dokument )?(?:mit dem titel )?"
            + Dokumentbezug.ZITAT + "|es|das|(?:das|dieses) dokument|(?:die|diese) datei)";

    private static final List<Pattern> MUSTER = Auftrag.muster(
            Auftrag.KEINE_FRAGE + Auftrag.BITTE + "(?:lösche?|entferne?) (?:bitte )?" + WELCHES + "(?: bitte| wieder)*",
            Auftrag.KEINE_FRAGE + Auftrag.BITTE + WELCHES + " (?:bitte |wieder )?(?:löschen|entfernen|wegwerfen)",
            Auftrag.KEINE_FRAGE + Auftrag.BITTE + "(?:wirf|schmei(?:ß|ss)e?) (?:bitte )?" + WELCHES
                    + " (?:bitte )?weg(?: bitte)?",
            Auftrag.KEINE_FRAGE + Auftrag.BITTE + "(?:lege?|verschiebe?|wirf|packe?) (?:bitte )?" + WELCHES
                    + " (?:bitte )?in den papierkorb",
            Auftrag.KEINE_FRAGE + Auftrag.BITTE + WELCHES
                    + " (?:bitte )?in den papierkorb (?:legen|verschieben|werfen|packen)");

    private final Dokumente dokumente;
    private final Loeschaktion loeschen;

    LoeschenImChat(Dokumente dokumente, Loeschaktion loeschen) {
        this.dokumente = dokumente;
        this.loeschen = loeschen;
    }

    @Override
    public List<String> beispiele() {
        return List.of(
                BEISPIEL,
                "Lösche das",
                "Kannst du das Dokument „Alter Bescheid“ löschen?",
                "Leg Dokument 12 in den Papierkorb",
                "Wirf Dokument 12 weg");
    }

    @Override
    public @Nullable Vorbereitung bereiteVor(Auftrag auftrag) {
        for (Pattern muster : MUSTER) {
            Matcher treffer = muster.matcher(auftrag.text());
            if (treffer.matches()) {
                return bereiteVor(auftrag, treffer.group("welches"));
            }
        }
        return null;
    }

    private Vorbereitung bereiteVor(Auftrag auftrag, String welches) {
        List<Dokument> gemeint = Dokumentbezug.aus(welches).findeEigeneZuerst(dokumente, auftrag);
        if (gemeint.isEmpty()) {
            return new Vorbereitung(Dokumentbezug.unbekannt(BEISPIEL), null, List.of());
        }
        if (gemeint.size() > 1) {
            return new Vorbereitung(Dokumentbezug.welches(gemeint, BEISPIEL), null, Dokumentbezug.genannt(gemeint));
        }
        try {
            // Ohne Karte des Dokuments: Nach dem Löschen verschwände mit ihr auch die Nachricht samt „Rückgängig“.
            return new Vorbereitung(
                    Text.von("chat.vorbereitet"), loeschen.plane(auftrag.ich(), gemeint.getFirst()), List.of());
        } catch (Abgelehnt e) {
            return new Vorbereitung(e.text(), null, gemeint);
        }
    }
}
