package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Lesen;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.formulare.OffeneFormulare;
import io.github.damaurer.wuehlmaus.formulare.OffeneFormulare.OffenesFormular;
import java.util.List;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Zeigt die vorausgefüllten Formulare, die noch zu prüfen sind. */
@Component
class FormulareZeigen implements Lesen {

    /** Die übrigen stehen auf der Seite. */
    private static final int GEZEIGT_HOECHSTENS = 5;

    private static final List<Pattern> MUSTER = Auftrag.muster(
            "welche formulare (?:sind|habe ich)(?: denn| noch)* (?:offen|auszufüllen|fällig)",
            "welche formulare (?:muss|soll|kann) ich(?: denn| noch)* (?:ausfüllen|prüfen|abschicken|fertigstellen)",
            Auftrag.BITTE + "(?:zeige?|öffne) (?:mir )?(?:bitte )?(?:die |alle |meine )?"
                    + "(?:offenen |vorausgefüllten |ausgefüllten )?formulare",
            "(?:gibt es|habe ich)(?: denn| noch)* (?:offene |vorausgefüllte )?formulare(?: zum ausfüllen)?");

    private final OffeneFormulare formulare;

    FormulareZeigen(OffeneFormulare formulare) {
        this.formulare = formulare;
    }

    @Override
    public List<String> beispiele() {
        return List.of(
                "Welche Formulare muss ich noch ausfüllen?",
                "Welche Formulare sind offen?",
                "Zeig mir die offenen Formulare");
    }

    @Override
    public @Nullable Auskunft lies(Auftrag auftrag) {
        if (!auftrag.passtZu(MUSTER)) {
            return null;
        }
        List<Dokument> offene = formulare.liste(auftrag.ich(), Vorfilter.FUER_MICH).stream()
                .map(OffenesFormular::dokument)
                .toList();
        return new Auskunft(
                Text.von("chat.formular.offene", "anzahl", offene.size()),
                offene.stream().limit(GEZEIGT_HOECHSTENS).toList(),
                List.of(),
                Sprungziel.FORMULARE);
    }
}
