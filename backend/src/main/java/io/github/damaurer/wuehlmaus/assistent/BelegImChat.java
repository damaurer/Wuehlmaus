package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.steuern.Belegaktion;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** „Nimm Dokument 12 in die Steuermappe auf“ und wieder heraus. */
@Component
class BelegImChat implements Chatfunktion.Aendern {

    private static final String BEISPIEL = "Nimm Dokument 12 in die Steuermappe auf.";

    private static final String MAPPE = "(?:die |der |meine |meiner |unsere |unserer )?steuermappe";

    private static final List<Pattern> HINEIN = Auftrag.muster(
            Auftrag.BITTE + "(?:nimm|nehme?|leg|lege|pack|packe|tu|tue|steck|stecke) (?<was>.+?) (?:mit )?in " + MAPPE
                    + "(?: auf| rein| hinein)?",
            Auftrag.BITTE + "füge? (?<was>.+?) (?:zu |zur )?" + MAPPE + " hinzu",
            Auftrag.KEINE_FRAGE + "(?<was>.+?) (?:gehört|soll|kommt|muss) (?:auch )?in " + MAPPE);

    private static final List<Pattern> HERAUS = Auftrag.muster(
            Auftrag.BITTE + "(?:nimm|nehme?|entferne?|lösche?|streiche?) (?<was>.+?) (?:wieder )?aus " + MAPPE
                    + "(?: raus| heraus)?",
            Auftrag.KEINE_FRAGE + "(?<was>.+?) (?:gehört|soll|kommt) (?:doch )?nicht in " + MAPPE);

    private final Dokumente dokumente;
    private final Belegaktion aktion;

    BelegImChat(Dokumente dokumente, Belegaktion aktion) {
        this.dokumente = dokumente;
        this.aktion = aktion;
    }

    @Override
    public List<String> beispiele() {
        return List.of(
                BEISPIEL,
                "Füge Dokument 12 zur Steuermappe hinzu",
                "Dokument 12 gehört in die Steuermappe",
                "Nimm Dokument 12 aus der Steuermappe",
                "Dokument 12 gehört nicht in die Steuermappe");
    }

    @Override
    public @Nullable Vorbereitung bereiteVor(Auftrag auftrag) {
        String heraus = was(auftrag, HERAUS);
        String gemeint = heraus == null ? was(auftrag, HINEIN) : heraus;
        return gemeint == null ? null : bereiteVor(auftrag, Dokumentbezug.aus(gemeint), heraus == null);
    }

    private static @Nullable String was(Auftrag auftrag, List<Pattern> alle) {
        return alle.stream()
                .map(muster -> muster.matcher(auftrag.text()))
                .filter(Matcher::matches)
                .map(treffer -> treffer.group("was"))
                .findFirst()
                .orElse(null);
    }

    private Vorbereitung bereiteVor(Auftrag auftrag, Dokumentbezug bezug, boolean aufnehmen) {
        List<Dokument> gemeint = bezug.findeEigeneZuerst(dokumente, auftrag);
        if (gemeint.isEmpty()) {
            return new Vorbereitung(Dokumentbezug.unbekannt(BEISPIEL), null, List.of());
        }
        if (gemeint.size() > 1) {
            return new Vorbereitung(Dokumentbezug.welches(gemeint, BEISPIEL), null, Dokumentbezug.genannt(gemeint));
        }
        try {
            return new Vorbereitung(Text.von("chat.vorbereitet"), aktion.plane(gemeint.getFirst(), aufnehmen), gemeint);
        } catch (Abgelehnt e) {
            return new Vorbereitung(
                    Text.von("chat.steuer.ohneJahr", "titel", gemeint.getFirst().titel()), null, gemeint);
        }
    }
}
