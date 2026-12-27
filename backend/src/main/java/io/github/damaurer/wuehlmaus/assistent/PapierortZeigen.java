package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Lesen;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Papieroriginale;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Sagt, wo das Original eines Dokuments auf Papier liegt. Wo die Datei liegt, zeigt die Karte darunter. Heißt kein
 * Dokument so, bleibt es eine Frage an die Dokumente.
 */
@Component
class PapierortZeigen implements Lesen {

    private static final String BEISPIEL = "Wo liegt das Original von Dokument 12?";

    private static final String WO = "(?:sag mir[, ]+)?(?:wo|in welche[mr] (?:raum|zimmer|schrank|regal|fach|kiste"
            + "|ordner|papierordner)) (?:liegt|liegen|ist|sind|steckt|finde ich|habe ich|haben wir)(?: denn| nochmal)?";

    private static final List<Pattern> MUSTER = Auftrag.muster(
            WO + " (?:das |mein |unser )?(?:papier)?original (?:von |vom |zu |zum |zur |des |der )?(?<was>.+?)"
                    + "(?: abgeheftet| abgelegt)?",
            WO + " (?<was>.+?)(?: (?:im original|auf papier|in papierform|abgeheftet|abgelegt))*",
            "(?:sag mir|weißt du|(?:kannst|könntest) du mir (?:bitte )?sagen)[, ]+wo (?:das original (?:von |vom |des |der )?)?"
                    + "(?<was>.+?)(?: (?:abgeheftet|abgelegt))? (?:liegt|ist)");

    /** Hier geht es sicher um Papier. Sonst könnte auch etwas gemeint sein, das in einem Dokument steht. */
    private static final Pattern PAPIER = Pattern.compile(
            "\\b(?:papier)?original|papier|abgeheftet|abgelegt|^.{0,20}in welche", Pattern.CASE_INSENSITIVE);

    private static final int NOTIZEN_HOECHSTENS = 3;

    private final Dokumente dokumente;

    PapierortZeigen(Dokumente dokumente) {
        this.dokumente = dokumente;
    }

    @Override
    public List<String> beispiele() {
        return List.of(
                BEISPIEL,
                "Wo ist Dokument 12?",
                "Wo finde ich das Original vom Dokument Nr. 12?",
                "In welchem Schrank liegt Dokument 12?",
                "Wo habe ich Dokument 12 abgeheftet?");
    }

    @Override
    public @Nullable Auskunft lies(Auftrag auftrag) {
        if (Faktfrage.aus(auftrag.text()) != null) {
            return null; // „Wo finde ich meine Steuernummer?“ will die Nummer und nicht den Brief.
        }
        for (Pattern muster : MUSTER) {
            Matcher treffer = muster.matcher(auftrag.text());
            if (treffer.matches()) {
                return zeige(auftrag, Dokumentbezug.aus(treffer.group("was")));
            }
        }
        return null;
    }

    private @Nullable Auskunft zeige(Auftrag auftrag, Dokumentbezug bezug) {
        // Nach dem Titel nur bei den eigenen, wie bei DokumentZeigen.
        List<Dokument> gemeint = bezug.finde(dokumente, auftrag.ich(), auftrag.ich(), auftrag.vorige());
        String titel = bezug.titel();
        if (gemeint.isEmpty() && titel != null && titel.length() > 3 && titel.endsWith("s")) {
            // „Das Original des Mietvertrags“
            titel = titel.substring(0, titel.length() - 1);
            gemeint = new Dokumentbezug(null, titel).finde(dokumente, auftrag.ich(), auftrag.ich(), auftrag.vorige());
        }
        String anfang = titel;
        if (anfang != null && !PAPIER.matcher(auftrag.text()).find()) {
            // „Wo liegt die Wohnung?“ meint nicht den „Mietvertrag Wohnung Gartenweg“.
            gemeint = gemeint.stream()
                    .filter(dokument -> dokument.titel().regionMatches(true, 0, anfang, 0, anfang.length()))
                    .toList();
        }
        // In einer Notiz kann stehen, wo etwas liegt. Selbst liegt sie nirgends.
        List<Dokument> notizen = titel == null
                ? gemeint.stream().filter(dokument -> dokument.notiz() != null).toList()
                : dokumente.notizenMit(auftrag.ich(), auftrag.ich(), titel, NOTIZEN_HOECHSTENS);
        gemeint = gemeint.stream().filter(dokument -> dokument.notiz() == null).toList();
        if (gemeint.isEmpty() && titel == null && !notizen.isEmpty()) {
            return new Auskunft(Text.von("chat.papierort.notiz"), notizen, List.of(), null);
        }
        if (gemeint.isEmpty()) {
            return titel == null ? new Auskunft(Dokumentbezug.unbekannt(BEISPIEL), List.of(), List.of(), null) : null;
        }
        List<Dokument> genannt = Dokumentbezug.genannt(gemeint);
        List<Text> saetze = new ArrayList<>();
        genannt.forEach(dokument -> saetze.add(Papieroriginale.satz(dokument.titel(), dokument.original())));
        if (gemeint.size() > genannt.size()) {
            saetze.add(Text.von("chat.dokument.weitere"));
        }
        if (!notizen.isEmpty()) {
            saetze.add(Text.von("chat.papierort.auchNotiz"));
        }
        List<Dokument> gezeigt =
                Stream.concat(genannt.stream(), notizen.stream()).toList();
        return new Auskunft(Text.von("chat.papierort", "saetze", saetze), gezeigt, List.of(), null);
    }
}
