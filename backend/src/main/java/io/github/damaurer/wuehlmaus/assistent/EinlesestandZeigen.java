package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Lesen;
import io.github.damaurer.wuehlmaus.einlesen.Einlesestand;
import io.github.damaurer.wuehlmaus.einlesen.Einlesestand.Stand;
import java.util.List;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Sagt, wie weit das Einlesen ist. Es zählt nur, was die Person sehen darf. */
@Component
class EinlesestandZeigen implements Lesen {

    private static final String DOKUMENTE = "(?:meine |unsere |die )?(?:dokumente|dateien)";
    private static final String GELESEN = "(?:ein|aus)?gelesen(?: worden)?";

    private static final List<Pattern> MUSTER = Auftrag.muster(
            "wie (?:weit |läuft |ist |steht es (?:um|mit) )+(?:das |dem )?einlesen.*",
            "(?:läuft|ist) das einlesen .*(?:noch|schon|fertig|abgeschlossen|durch).*|läuft das einlesen",
            "(?:.* )?stand (?:des einlesens|vom einlesen|beim einlesen).*",
            "wie viele " + DOKUMENTE + " (?:sind|wurden|hast du|warten) (?:.* )?" + GELESEN,
            "(?:sind|hast du|wurden) (?:schon |jetzt |inzwischen )?alle " + DOKUMENTE + " (?:.* )?" + GELESEN,
            "(?:welche|gibt es|wie viele) " + DOKUMENTE
                    + " .*(?:nicht (?:lesbar|(?:ein|aus)?gelesen|gelesen werden)|unlesbar).*");

    private final Einlesestand einlesestand;

    EinlesestandZeigen(Einlesestand einlesestand) {
        this.einlesestand = einlesestand;
    }

    @Override
    public List<String> beispiele() {
        return List.of(
                "Wie weit ist das Einlesen?",
                "Zeig mir den Stand des Einlesens",
                "Läuft das Einlesen noch?",
                "Sind schon alle Dokumente eingelesen?",
                "Wie viele Dokumente sind schon gelesen?",
                "Welche Dateien konnten nicht gelesen werden?");
    }

    @Override
    public @Nullable Auskunft lies(Auftrag auftrag) {
        return auftrag.passtZu(MUSTER)
                ? new Auskunft(text(einlesestand.stand()), List.of(), List.of(), Sprungziel.EINLESESTAND)
                : null;
    }

    static Text text(Stand stand) {
        if (stand.gefunden() == 0) {
            return Text.von("chat.einlesen.nichts");
        }
        if (stand.gelesen() == stand.gefunden()) {
            return Text.von("chat.einlesen.alle", "anzahl", stand.gefunden());
        }
        Text text = Text.von("chat.einlesen.gelesen", "gefunden", stand.gefunden(), "gelesen", stand.gelesen());
        if (stand.wartend() > 0) {
            text = text.dann(Text.von("chat.einlesen.wartend", "anzahl", stand.wartend()));
        }
        if (stand.gescheitert() > 0) {
            text = text.dann(Text.von("chat.einlesen.gescheitert", "anzahl", stand.gescheitert()));
        }
        if (stand.vonHand() > 0) {
            text = text.dann(Text.von("chat.einlesen.vonHand", "anzahl", stand.vonHand()));
        }
        return text;
    }
}
