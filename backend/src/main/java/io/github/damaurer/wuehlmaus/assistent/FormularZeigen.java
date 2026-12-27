package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Lesen;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.formulare.Formularansichten;
import io.github.damaurer.wuehlmaus.formulare.Formularansichten.Formularansicht;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Führt zu einem Formular, das die App vorausgefüllt hat. Was darin steht, zeigt das Dokument. */
@Component
class FormularZeigen implements Lesen {

    private static final String BEISPIEL = "Fülle Dokument 12 aus";

    private static final List<Pattern> MUSTER = Auftrag.muster(
            "füll(?:e|st du)? (?:mir )?(?:bitte )?(?<was>.+?)(?: für mich)?(?: bitte)? (?:vor)?aus",
            Auftrag.BITTE + "(?:mir )?(?<was>(?!welche ).+?)(?: für mich)?(?: bitte)? (?:vor)?ausfüllen",
            "(?:zeige?|öffne) (?:mir )?(?:bitte )?(?<was>.+?) ausgefüllt",
            "(?:zeige?|öffne) (?:mir )?(?:bitte )?(?:das|die) (?:voraus|aus)gefüllte (?:formular|datei|dokument)"
                    + "(?: zu (?<was>.+?))?");

    private final Dokumente dokumente;
    private final Formularansichten formulare;

    FormularZeigen(Dokumente dokumente, Formularansichten formulare) {
        this.dokumente = dokumente;
        this.formulare = formulare;
    }

    @Override
    public List<String> beispiele() {
        return List.of(BEISPIEL, "Fülle das Formular aus", "Zeig mir das ausgefüllte Formular");
    }

    @Override
    public @Nullable Auskunft lies(Auftrag auftrag) {
        for (Pattern muster : MUSTER) {
            Matcher treffer = muster.matcher(auftrag.text());
            if (treffer.matches()) {
                String was = treffer.group("was");
                return zeige(
                        auftrag,
                        Dokumentbezug.aus(was == null || was.matches("(?iu)(das|dieses) formular") ? null : was));
            }
        }
        return null;
    }

    private Auskunft zeige(Auftrag auftrag, Dokumentbezug bezug) {
        List<Dokument> gemeint = bezug.findeEigeneZuerst(dokumente, auftrag);
        if (gemeint.isEmpty()) {
            return new Auskunft(Dokumentbezug.unbekannt(BEISPIEL), List.of(), List.of(), null);
        }
        if (gemeint.size() > 1) {
            return new Auskunft(
                    Dokumentbezug.welches(gemeint, BEISPIEL), List.of(), Dokumentbezug.genannt(gemeint), null);
        }
        Formularansicht formular =
                formulare.zu(auftrag.ich(), gemeint.getFirst().nummer(), false);
        return new Auskunft(text(formular), gemeint, List.of(), null);
    }

    private static Text text(Formularansicht formular) {
        return switch (formular.lage()) {
            case KEINES -> Text.von("chat.formular.keines");
            case GESPERRT -> Text.von("formular.gesperrt");
            case WARTET -> formular.llmFehlt() ? Text.von("formular.wartet.ohneLlm") : Text.von("formular.wartet");
            case BEREIT -> {
                if (!formular.fuerMich()) {
                    yield formular.betroffene().isEmpty()
                            ? Text.von("chat.formular.andere")
                            : Text.von("chat.formular.betrifft", "namen", String.join(", ", formular.betroffene()));
                }
                if (!formular.istErledigt() && formular.unsicher()) {
                    yield Text.von("chat.formular.papier", "gefuellt", formular.gefuellt());
                }
                yield formular.istErledigt()
                        ? Text.von("chat.formular.erledigt")
                        : Text.von("chat.formular.bereit", "gefuellt", formular.gefuellt(), "offen", formular.leer());
            }
        };
    }
}
