package io.github.damaurer.wuehlmaus.assistent;

import static java.util.stream.Collectors.joining;

import io.github.damaurer.wuehlmaus.aktionen.Plan;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Aendern;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Lesen;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Springen;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Nachricht;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Alles, was sich per Nachricht erledigen lässt. Welche Funktion gemeint ist, bestimmen feste Regeln allein
 * aus der Nachricht der Person, bevor Text aus Dokumenten dazukommt. Deshalb kann ein Dokument nie eine
 * auslösen.
 */
@Component
class Funktionskatalog {

    /** Weder Funktion noch Frage. Das LLM behauptete hier sonst womöglich, es habe etwas geändert. */
    private static final List<Pattern> AENDERUNGSWUNSCH = Auftrag.muster(
            Auftrag.KEINE_FRAGE + Auftrag.BITTE
                    + "(?:(?:lösche?|entferne?|verschiebe?|archiviere?|beschränke?|sperre?|ändere?|korrigiere?"
                    + "|verschicke?|benenne)|(?:schicke?|sende?|maile?|teile?)(?! (?:mir|uns)\\b)) .+",
            Auftrag.KEINE_FRAGE + Auftrag.BITTE
                    + "(?:lege?|trage?|ordne|sortiere?|füge?|gib|lade?|spiele?|setze?|leite?) .+"
                    + " (?:an|ab|ein|zu|hinzu|frei|hoch|zurück|weiter)",
            Auftrag.KEINE_FRAGE + Auftrag.BITTE + "ordne .+ (?:zu|in|unter) .+",
            Auftrag.KEINE_FRAGE + Auftrag.BITTE
                    + "(?:erstelle?|mache?) (?:mir )?(?:eine?n? )?(?:neue[nrs]? )?(?:unter)?(?:ordner|kategorie|gruppe)\\b.*",
            "(?:kannst du|könntest du|würdest du|ich möchte|ich will|bitte) (?!(?:mir|uns)\\b).+"
                    + " (?:löschen|entfernen|verschieben|archivieren|beschränken|sperren|ändern|korrigieren"
                    + "|umsortieren|einsortieren|verschicken|schicken|senden|mailen|weiterleiten|freigeben|eintragen|zuordnen|hochladen)");

    /**
     * Was die App selbst geantwortet hat.
     *
     * @param gezeigt erscheinen als Karten
     * @param genannt alle, von denen im Text oder im Plan etwas steht
     */
    record Ergebnis(
            String text,
            List<Dokument> gezeigt,
            List<Dokument> genannt,
            @Nullable Plan<?> plan,
            @Nullable Sprungziel sprung) {

        private static Ergebnis nurText(String text) {
            return new Ergebnis(text, List.of(), List.of(), null, null);
        }
    }

    private final List<Chatfunktion> funktionen;

    Funktionskatalog(List<Chatfunktion> funktionen) {
        this.funktionen = List.copyOf(funktionen);
    }

    List<Chatfunktion> funktionen() {
        return funktionen;
    }

    /**
     * Ändert nichts. Eine Änderung steht nur als Plan im Ergebnis.
     *
     * @param vorige die letzte Antwort im Gespräch, fehlt am Anfang
     * @return {@code null}, wenn die Nachricht eine Frage an die Dokumente ist
     */
    @Nullable
    Ergebnis nimmAn(UUID ich, String nachricht, @Nullable Nachricht vorige) {
        Auftrag auftrag = Auftrag.aus(ich, nachricht, vorige);
        Map<Chatfunktion, Ergebnis> treffer = new LinkedHashMap<>();
        for (Chatfunktion funktion : funktionen) {
            Ergebnis ergebnis = frage(funktion, auftrag);
            if (ergebnis != null) {
                treffer.put(funktion, ergebnis);
            }
        }
        if (treffer.size() > 1) {
            return Ergebnis.nurText("Das kann ich auf mehrere Arten verstehen. Was davon meinst du? Zum Beispiel:\n"
                    + beispiele(List.copyOf(treffer.keySet())));
        }
        if (treffer.size() == 1) {
            return treffer.values().iterator().next();
        }
        return auftrag.passtZu(AENDERUNGSWUNSCH)
                ? Ergebnis.nurText("Das kann ich im Chat nicht erledigen, es hat sich nichts geändert. Was hier geht,"
                        + " zum Beispiel:\n" + beispiele(funktionen)
                        + "\n\nWolltest du etwas aus deinen Dokumenten wissen, stell es bitte als Frage.")
                : null;
    }

    private static @Nullable Ergebnis frage(Chatfunktion funktion, Auftrag auftrag) {
        return switch (funktion) {
            case Lesen lesen -> {
                var auskunft = lesen.lies(auftrag);
                if (auskunft == null) {
                    yield null;
                }
                List<Dokument> genannt = new ArrayList<>(auskunft.gezeigt());
                genannt.addAll(auskunft.genannt());
                yield new Ergebnis(auskunft.text(), auskunft.gezeigt(), genannt, null, auskunft.sprung());
            }
            case Aendern aendern -> {
                var vorbereitung = aendern.bereiteVor(auftrag);
                yield vorbereitung == null
                        ? null
                        : new Ergebnis(
                                vorbereitung.text(),
                                vorbereitung.plan() == null ? List.of() : vorbereitung.dokumente(),
                                vorbereitung.dokumente(),
                                vorbereitung.plan(),
                                null);
            }
            case Springen springen -> {
                var hinweis = springen.zeigeWeg(auftrag);
                yield hinweis == null ? null : new Ergebnis(hinweis.text(), List.of(), List.of(), null, hinweis.ziel());
            }
        };
    }

    private static String beispiele(List<Chatfunktion> funktionen) {
        return funktionen.stream()
                .map(funktion -> "– " + funktion.beispiele().getFirst())
                .collect(joining("\n"));
    }
}
