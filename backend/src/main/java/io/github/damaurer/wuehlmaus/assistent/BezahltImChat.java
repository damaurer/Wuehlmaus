package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.fakten.Bezahlung;
import io.github.damaurer.wuehlmaus.fakten.Fristen;
import io.github.damaurer.wuehlmaus.fakten.Fristen.Frist;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** „Ich habe Dokument 12 bezahlt“: Die Rechnung ist nicht mehr offen. */
@Component
class BezahltImChat implements Chatfunktion.Aendern {

    private static final String BEISPIEL = "Ich habe Dokument 12 bezahlt.";

    private static final String JETZT = "(?:(?:jetzt|schon|gerade|eben|heute|gestern|bereits|inzwischen) )*";
    private static final String TAT = "(?:bezahlt|beglichen|überwiesen)";

    private static final List<Pattern> MUSTER = Auftrag.muster(
            "(?:(?:ich|wir) hab(?:e|en)?|hab(?:e|en)? (?!ich |wir |du )) ?" + JETZT + "(?<was>.+?) " + JETZT + TAT,
            Auftrag.KEINE_FRAGE + "(?<was>.+?) ist " + JETZT + TAT,
            Auftrag.BITTE + "(?:markiere?|kennzeichne|hake?) (?<was>.+?) als (?:bezahlt|beglichen)(?: ab)?");

    private final Dokumente dokumente;
    private final Fristen fristen;
    private final Bezahlung bezahlung;

    BezahltImChat(Dokumente dokumente, Fristen fristen, Bezahlung bezahlung) {
        this.dokumente = dokumente;
        this.fristen = fristen;
        this.bezahlung = bezahlung;
    }

    @Override
    public List<String> beispiele() {
        return List.of(
                BEISPIEL, "Dokument 12 ist schon bezahlt", "Markiere Dokument 12 als bezahlt", "Ich habe sie bezahlt");
    }

    @Override
    public @Nullable Vorbereitung bereiteVor(Auftrag auftrag) {
        for (Pattern muster : MUSTER) {
            Matcher treffer = muster.matcher(auftrag.text());
            if (treffer.matches()) {
                return bereiteVor(auftrag, Rechnungsbezug.aus(treffer.group("was"), auftrag));
            }
        }
        return null;
    }

    private @Nullable Vorbereitung bereiteVor(Auftrag auftrag, Dokumentbezug bezug) {
        List<Dokument> gemeint = bezug.findeEigeneZuerst(dokumente, auftrag);
        List<Dokument> offene = gemeint.stream()
                .filter(dokument -> offene(auftrag, dokument).isPresent())
                .toList();
        if (offene.size() == 1) {
            Dokument dokument = offene.getFirst();
            return new Vorbereitung(
                    Text.von("chat.vorbereitet"),
                    bezahlung.plane(auftrag.ich(), offene(auftrag, dokument).orElseThrow()),
                    offene);
        }
        if (offene.size() > 1) {
            return new Vorbereitung(Dokumentbezug.welches(offene, BEISPIEL), null, Dokumentbezug.genannt(offene));
        }
        // „Ich habe die Miete bezahlt“ muss kein Dokument meinen.
        if (bezug.titel() != null) {
            return null;
        }
        if (gemeint.size() != 1) {
            return new Vorbereitung(Dokumentbezug.unbekannt(BEISPIEL), null, List.of());
        }
        Dokument dokument = gemeint.getFirst();
        return new Vorbereitung(
                fristen.zahlungen(auftrag.ich(), dokument.nummer()).isEmpty()
                        ? Text.von("chat.bezahlt.ohneFrist", "titel", dokument.titel())
                        : Text.von("chat.bezahlt.schon", "titel", dokument.titel()),
                null,
                gemeint);
    }

    private Optional<Frist> offene(Auftrag auftrag, Dokument dokument) {
        return fristen.zahlungen(auftrag.ich(), dokument.nummer()).stream()
                .filter(frist -> frist.erledigt() == null)
                .findFirst();
    }
}
