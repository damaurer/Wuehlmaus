package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Lesen;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.formulare.OffeneFormulare;
import io.github.damaurer.wuehlmaus.formulare.OffeneFormulare.OffenesFormular;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** „Schick das Formular ab“ zeigt das Formular. Prüfen und abschicken kann es nur die Person selbst. */
@Component
class FormularSenden implements Lesen {

    private static final String BEISPIEL = "Schick das Formular in Dokument 12 ab";

    private static final String FORMULAR = "(?:das|dieses|mein) (?:ausgefüllte |fertige |unterschriebene )?formular"
            + "(?: (?:in|aus|zu|zum|zur|von) (?<was>.+?))?(?: per e-?mail)?(?: an (?!mich\\b|uns\\b).{1,60}?)?(?: per e-?mail)?";

    private static final List<Pattern> MUSTER = Auftrag.muster(
            Auftrag.BITTE + "(?:ver)?(?:schicke?|sende?) (?:bitte )?" + FORMULAR + "(?: ab| los| zurück)?",
            Auftrag.BITTE + FORMULAR + "(?: bitte)? (?:ab|zurück|ver)?(?:schicken|senden)");

    private final Dokumente dokumente;
    private final OffeneFormulare formulare;

    FormularSenden(Dokumente dokumente, OffeneFormulare formulare) {
        this.dokumente = dokumente;
        this.formulare = formulare;
    }

    @Override
    public List<String> beispiele() {
        return List.of(
                BEISPIEL,
                "Schick das Formular ab",
                "Schick das ausgefüllte Formular per E-Mail an die Stadt",
                "Kannst du das Formular verschicken?");
    }

    /** Auch „Schick … per E-Mail“ meint hier das Formular und nicht den Postausgang. */
    @Override
    public boolean gehtVor() {
        return true;
    }

    @Override
    public @Nullable Auskunft lies(Auftrag auftrag) {
        for (Pattern muster : MUSTER) {
            Matcher treffer = muster.matcher(auftrag.text());
            if (treffer.matches()) {
                return zeige(auftrag, treffer.group("was"));
            }
        }
        return null;
    }

    private Auskunft zeige(Auftrag auftrag, @Nullable String was) {
        List<Dokument> gemeint = Dokumentbezug.aus(was).findeEigeneZuerst(dokumente, auftrag);
        if (was == null) {
            List<Dokument> offene = formulare.liste(auftrag.ich(), Vorfilter.FUER_MICH).stream()
                    .map(OffenesFormular::dokument)
                    .toList();
            List<Dokument> vorige = gemeint.stream()
                    .filter(dokument ->
                            offene.stream().anyMatch(eines -> eines.id().equals(dokument.id())))
                    .toList();
            gemeint = vorige.isEmpty() ? offene : vorige;
            if (gemeint.isEmpty()) {
                return new Auskunft(Text.von("chat.formular.keinesZuSenden"), List.of(), List.of(), null);
            }
        }
        if (gemeint.isEmpty()) {
            return new Auskunft(Dokumentbezug.unbekannt(BEISPIEL), List.of(), List.of(), null);
        }
        if (gemeint.size() > 1) {
            return new Auskunft(
                    Dokumentbezug.welches(gemeint, BEISPIEL), List.of(), Dokumentbezug.genannt(gemeint), null);
        }
        Dokument dokument = gemeint.getFirst();
        return new Auskunft(
                formulare.istOffen(auftrag.ich(), dokument.nummer())
                        ? Text.von("chat.formular.senden")
                        : Text.von("chat.formular.nichtOffen", "titel", dokument.titel()),
                List.of(dokument),
                List.of(),
                null);
    }
}
