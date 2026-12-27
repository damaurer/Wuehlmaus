package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.aktionen.Plan;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Aendern;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Lesen;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Nachschlagen;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Springen;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Faktantwort;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Nachricht;
import io.github.damaurer.wuehlmaus.assistent.Sprungziel.Sprungangaben;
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
     * @param suchtext für eine Karte, mit der die Person im Web suchen kann
     */
    record Ergebnis(
            Text text,
            List<Dokument> gezeigt,
            List<Dokument> genannt,
            @Nullable Plan<?> plan,
            @Nullable Sprungziel sprung,
            @Nullable Sprungangaben angaben,
            @Nullable String suchtext) {

        private Ergebnis(
                Text text,
                List<Dokument> gezeigt,
                List<Dokument> genannt,
                @Nullable Plan<?> plan,
                @Nullable Sprungziel sprung,
                @Nullable Sprungangaben angaben) {
            this(text, gezeigt, genannt, plan, sprung, angaben, null);
        }

        private static Ergebnis nurText(Text text) {
            return new Ergebnis(text, List.of(), List.of(), null, null, null);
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
     * @param genannte siehe {@link Auftrag}
     * @return {@code null}, wenn die Nachricht eine Frage an die Dokumente ist
     */
    @Nullable
    Ergebnis nimmAn(UUID ich, String nachricht, @Nullable Nachricht vorige, List<Faktantwort> genannte) {
        return nimmAn(Auftrag.aus(ich, nachricht, vorige, genannte));
    }

    @Nullable
    Ergebnis nimmAn(Auftrag auftrag) {
        Map<Chatfunktion, Ergebnis> treffer = new LinkedHashMap<>();
        for (Chatfunktion funktion : funktionen) {
            Ergebnis ergebnis = frage(funktion, auftrag);
            if (ergebnis != null && funktion.gehtVor()) {
                return ergebnis;
            }
            if (ergebnis != null) {
                treffer.put(funktion, ergebnis);
            }
        }
        if (treffer.size() > 1) {
            return Ergebnis.nurText(Text.von("chat.mehrdeutig", "beispiele", beispiele(List.copyOf(treffer.keySet()))));
        }
        if (treffer.size() == 1) {
            return treffer.values().iterator().next();
        }
        return auftrag.passtZu(AENDERUNGSWUNSCH)
                ? Ergebnis.nurText(Text.von("chat.gehtHierNicht", "beispiele", beispiele(funktionen)))
                : null;
    }

    /** Klingt nach einem Auftrag, aber keiner Funktion ist klar, was sie tun soll. */
    Text rueckfrage() {
        return Text.von("chat.auftragUnklar", "beispiele", beispiele(funktionen));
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
                yield new Ergebnis(
                        auskunft.text(), auskunft.gezeigt(), genannt, null, auskunft.sprung(), auskunft.angaben());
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
                                null,
                                null);
            }
            case Nachschlagen nachschlagen -> {
                var vorschlag = nachschlagen.schlageVor(auftrag);
                yield vorschlag == null
                        ? null
                        : new Ergebnis(
                                vorschlag.text(),
                                List.of(),
                                vorschlag.genannt(),
                                null,
                                vorschlag.sprung(),
                                null,
                                vorschlag.suchtext());
            }
            case Springen springen -> {
                var hinweis = springen.zeigeWeg(auftrag);
                yield hinweis == null
                        ? null
                        : new Ergebnis(
                                hinweis.text(), List.of(), hinweis.genannt(), null, hinweis.ziel(), hinweis.angaben());
            }
        };
    }

    /** Auf Deutsch, denn nur das versteht der Katalog. */
    private static List<String> beispiele(List<Chatfunktion> funktionen) {
        return funktionen.stream()
                .map(funktion -> "– " + funktion.beispiele().getFirst())
                .toList();
    }
}
