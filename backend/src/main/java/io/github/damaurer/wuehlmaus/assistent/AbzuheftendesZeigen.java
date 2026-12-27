package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Lesen;
import io.github.damaurer.wuehlmaus.dokumente.Abheften;
import io.github.damaurer.wuehlmaus.dokumente.Abheften.Abheftliste;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import java.util.List;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Nennt das Papier, um das sich die Person kümmert und das noch in seinen Ordner muss. */
@Component
class AbzuheftendesZeigen implements Lesen {

    /** Die übrigen stehen in der Liste. */
    private static final int GENANNT_HOECHSTENS = 5;

    private static final String NOCH = "(?: (?:denn|noch|alles|jetzt|heute|alle))*";

    private static final List<Pattern> MUSTER = Auftrag.muster(
            "was (?:muss|soll|kann) ich" + NOCH + " (?:abheften|einheften)",
            "was (?:ist|gibt es|liegt)" + NOCH + " (?:abzuheften|einzuheften|zum abheften)",
            "(?:welche[sr]? |welches )" + AbheftenImChat.PAPIER + " (?:muss|soll|kann) ich" + NOCH
                    + " (?:abheften|einheften)",
            "(?:welche[sr]? |welches )" + AbheftenImChat.PAPIER + " (?:ist|sind|muss|müssen)" + NOCH
                    + " (?:abzuheften|einzuheften|nicht abgeheftet|abgeheftet werden)",
            Auftrag.BITTE + "(?:öffne|zeige?|drucke?)(?: mir| uns)?(?: bitte)?"
                    + " (?:(?:den|einen) laufzettel|(?:die liste )?was noch abzuheften ist)(?: an| aus)?",
            Auftrag.BITTE + "den laufzettel (?:öffnen|zeigen|anzeigen|drucken|ausdrucken)");

    private final Abheften abheften;

    AbzuheftendesZeigen(Abheften abheften) {
        this.abheften = abheften;
    }

    @Override
    public List<String> beispiele() {
        return List.of(
                "Was muss ich noch abheften?",
                "Was ist noch abzuheften?",
                "Welche Briefe sind noch nicht abgeheftet?",
                "Zeig mir den Laufzettel");
    }

    @Override
    public @Nullable Auskunft lies(Auftrag auftrag) {
        if (!auftrag.passtZu(MUSTER)) {
            return null;
        }
        Abheftliste liste = abheften.liste(auftrag.ich(), Vorfilter.FUER_MICH);
        if (liste.anzahl() == 0) {
            return new Auskunft(Text.von("chat.abheften.nichts"), List.of(), List.of(), Sprungziel.ABHEFTEN);
        }
        List<Dokument> genannt =
                liste.dokumente().stream().limit(GENANNT_HOECHSTENS).toList();
        Text text = Text.von(
                "chat.abheften.liste",
                "anzahl",
                liste.anzahl(),
                "gezeigt",
                genannt.size(),
                "dokumente",
                genannt.stream().map(AbzuheftendesZeigen::zeile).toList());
        return new Auskunft(text, genannt, List.of(), Sprungziel.ABHEFTEN);
    }

    private static Text zeile(Dokument dokument) {
        return Text.von(
                "chat.abheften.zeile",
                "nummer",
                Long.toString(dokument.nummer()),
                "titel",
                dokument.titel(),
                "ort",
                String.join(" › ", dokument.original().ort()));
    }
}
