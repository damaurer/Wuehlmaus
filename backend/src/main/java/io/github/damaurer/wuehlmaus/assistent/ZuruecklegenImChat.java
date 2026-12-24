package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Zuruecklegen;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Legt die Datei eines Dokuments dorthin zurück, wo sie vor dem letzten Verschieben lag. */
@Component
class ZuruecklegenImChat implements Chatfunktion.Aendern {

    private static final String BEISPIEL = "Leg die Datei von Dokument 12 zurück.";

    private static final String ZIEL = "(?<ziel>" + Dokumentbezug.ZITAT + "|.+?)";

    private static final List<Pattern> MUSTER = Stream.of(
                    "leg(?:e)? (?:bitte )?(?:die )?datei (?:von|vom|zu|zum) " + ZIEL + " (?:wieder )?zurück",
                    "leg(?:e)? (?:bitte )?(?<ziel>es|sie|die datei|das dokument) (?:bitte )?(?:wieder )?zurück",
                    "(?:mach(?:e)?|nimm) (?:bitte )?das verschieben (?:von|vom|der|des) " + ZIEL
                            + " (?:wieder )?(?:rückgängig|zurück)")
            .map(text -> Pattern.compile(
                    "^" + Auftrag.KEINE_FRAGE + Auftrag.BITTE + text + "(?: bitte)?$",
                    Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE))
            .toList();

    private final Dokumente dokumente;
    private final Zuruecklegen zuruecklegen;

    ZuruecklegenImChat(Dokumente dokumente, Zuruecklegen zuruecklegen) {
        this.dokumente = dokumente;
        this.zuruecklegen = zuruecklegen;
    }

    @Override
    public List<String> beispiele() {
        return List.of(BEISPIEL, "Leg es zurück", "Mach das Verschieben von „Mietvertrag“ rückgängig");
    }

    @Override
    public @Nullable Vorbereitung bereiteVor(Auftrag auftrag) {
        Dokumentbezug bezug = bezug(auftrag.text());
        if (bezug == null) {
            return null;
        }
        List<Dokument> gemeint = bezug.finde(dokumente, auftrag.ich(), auftrag.ich(), auftrag.vorige());
        if (gemeint.isEmpty() && bezug.titel() != null) {
            gemeint = bezug.finde(dokumente, auftrag.ich(), null, auftrag.vorige());
        }
        if (gemeint.isEmpty()) {
            return new Vorbereitung(Dokumentbezug.unbekannt(BEISPIEL), null, List.of());
        }
        if (gemeint.size() > 1) {
            return new Vorbereitung(Dokumentbezug.welches(gemeint, BEISPIEL), null, Dokumentbezug.genannt(gemeint));
        }
        try {
            return new Vorbereitung(
                    Text.von("chat.vorbereitet"), zuruecklegen.plane(auftrag.ich(), gemeint.getFirst()), gemeint);
        } catch (Abgelehnt e) {
            return new Vorbereitung(e.text(), null, gemeint);
        }
    }

    private static @Nullable Dokumentbezug bezug(String nachricht) {
        String text = Auftrag.einzeilig(nachricht);
        for (Pattern muster : MUSTER) {
            Matcher treffer = muster.matcher(text);
            if (treffer.matches()) {
                return Dokumentbezug.aus(treffer.group("ziel"));
            }
        }
        return null;
    }
}
