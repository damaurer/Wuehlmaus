package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Lesen;
import io.github.damaurer.wuehlmaus.dokumente.Beschraenkungen;
import io.github.damaurer.wuehlmaus.dokumente.Beschraenkungen.Sichtbarkeit;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Sagt, wer ein Dokument sehen darf. Nur nach Nummer oder „das“, denn „Wer sieht die Wohnung?“ ist eine Frage. */
@Component
class SichtbarkeitZeigen implements Lesen {

    private static final String BEISPIEL = "Wer kann Dokument 12 sehen?";

    private static final List<Pattern> MUSTER = Auftrag.muster(
            "(?:wer|für wen) (?:alles )?(?:kann|darf|ist|sieht) (?<was>.+?)(?: alles)?(?: sehen| sichtbar)?");

    private final Dokumente dokumente;
    private final Beschraenkungen beschraenkungen;

    SichtbarkeitZeigen(Dokumente dokumente, Beschraenkungen beschraenkungen) {
        this.dokumente = dokumente;
        this.beschraenkungen = beschraenkungen;
    }

    @Override
    public List<String> beispiele() {
        return List.of(BEISPIEL, "Wer sieht Dokument 12?", "Für wen ist das Dokument sichtbar?");
    }

    @Override
    public @Nullable Auskunft lies(Auftrag auftrag) {
        for (Pattern muster : MUSTER) {
            Matcher treffer = muster.matcher(auftrag.text());
            if (treffer.matches()) {
                Dokumentbezug bezug = Dokumentbezug.aus(treffer.group("was"));
                return bezug.titel() == null ? zeige(auftrag, bezug) : null;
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
        Sichtbarkeit sichtbarkeit =
                beschraenkungen.sichtbarkeit(auftrag.ich(), gemeint.getFirst().id());
        Text text = sichtbarkeit.alle()
                ? Text.von("chat.sichtbarkeit.alle")
                : Text.von("chat.sichtbarkeit.nur", "namen", String.join(", ", sichtbarkeit.sehen()));
        return new Auskunft(text, gemeint, List.of(), null);
    }
}
