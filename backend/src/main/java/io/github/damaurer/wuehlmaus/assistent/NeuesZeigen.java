package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Lesen;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.dokumente.Vorschlaege;
import io.github.damaurer.wuehlmaus.dokumente.Vorschlaege.Vorschlag;
import io.github.damaurer.wuehlmaus.dokumente.Vorschlaege.Vorschlagsliste;
import java.util.List;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Nennt Dokumente, um die sich die Person kümmert und deren Ordner noch ein Vorschlag ist. */
@Component
class NeuesZeigen implements Lesen {

    /** Die übrigen stehen im Eingang. */
    private static final int GENANNT_HOECHSTENS = 5;

    private static final String JETZT = "(?: (?:denn|noch|heute|so|alles|jetzt|hier|bei mir|dazugekommen))*";
    private static final String VORSCHLAEGE =
            "(?:(?:die |meine )?(?:neuen dokumente|(?:offenen |neuen )?vorschläge)" + "|(?:den |meinen )?eingang)";

    private static final List<Pattern> MUSTER = Auftrag.muster(
            "(?:und )?was (?:ist|gibt es|gibt's)" + JETZT + " neue?s?" + JETZT,
            "gibt es" + JETZT + " (?:etwas |was )?(?:neues|neue dokumente|neue vorschläge|offene vorschläge)" + JETZT,
            "welche (?:dokumente|vorschläge) sind" + JETZT + " (?:neu|offen)" + JETZT,
            Auftrag.BITTE + "(?:zeige?|öffne)(?: mir| uns)?(?: bitte)? " + VORSCHLAEGE,
            "(?:was|wie viel) (?:liegt|ist) (?:noch )?im eingang");

    private final Vorschlaege vorschlaege;

    NeuesZeigen(Vorschlaege vorschlaege) {
        this.vorschlaege = vorschlaege;
    }

    @Override
    public List<String> beispiele() {
        return List.of(
                "Was ist neu?",
                "Was gibt es heute Neues?",
                "Gibt es neue Dokumente?",
                "Zeig mir die offenen Vorschläge",
                "Welche Vorschläge sind noch offen?",
                "Was liegt im Eingang?");
    }

    @Override
    public @Nullable Auskunft lies(Auftrag auftrag) {
        if (!auftrag.passtZu(MUSTER)) {
            return null;
        }
        Vorschlagsliste liste = vorschlaege.liste(auftrag.ich(), Vorfilter.FUER_MICH, null, 0);
        long offen = liste.anzahl().offen();
        if (offen == 0) {
            return new Auskunft(Text.von("chat.neu.nichts"), List.of(), List.of(), null);
        }
        List<Vorschlag> genannt =
                liste.vorschlaege().stream().limit(GENANNT_HOECHSTENS).toList();
        Text text = Text.von(
                "chat.neu.vorschlaege",
                "anzahl",
                offen,
                "unsicher",
                liste.anzahl().unsicher(),
                "gezeigt",
                genannt.size(),
                "dokumente",
                genannt.stream().map(NeuesZeigen::zeile).toList());
        List<Dokument> dokumente = genannt.stream().map(Vorschlag::dokument).toList();
        return new Auskunft(text, dokumente, List.of(), Sprungziel.EINGANG);
    }

    private static Text zeile(Vorschlag vorschlag) {
        return Text.von(
                "chat.neu.zeile",
                "nummer",
                Long.toString(vorschlag.dokument().nummer()),
                "titel",
                vorschlag.dokument().titel(),
                "ordner",
                String.join(" / ", vorschlag.ordner()));
    }
}
