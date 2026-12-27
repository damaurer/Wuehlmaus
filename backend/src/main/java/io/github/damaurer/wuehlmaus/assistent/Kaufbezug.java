package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.kaeufe.Kaeufe;
import io.github.damaurer.wuehlmaus.kaeufe.Kaeufe.Kauf;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/** Welchen Kauf die Person meint. */
@Component
class Kaufbezug {

    /** Sagt nichts darüber, welches Ding gemeint ist. */
    private static final Pattern FUELLWORT = Pattern.compile(
            "(?iU)\\b(?:der|die|das|dem|den|des|mein\\w{0,2}|unser\\w{0,2}|dies\\w{0,2}|alt\\w{0,2}|neu\\w{0,2}|kaputt\\w{0,2}|defekt\\w{0,2}"
                    + "|gekauft\\w{0,2}|blöd\\w{0,2}|von|vom|im|in|aus)\\b");

    private final Kaeufe kaeufe;

    Kaufbezug(Kaeufe kaeufe) {
        this.kaeufe = kaeufe;
    }

    /**
     * Die eigenen zuerst, und nur, wenn dort nichts passt, alle.
     *
     * @param was „die Waschmaschine“ oder „Dokument 12“
     */
    List<Kauf> finde(Auftrag auftrag, String was) {
        Long nummer = Dokumentbezug.aus(was).nummer();
        if (nummer != null) {
            try {
                Kauf kauf = kaeufe.zu(auftrag.ich(), nummer).kauf();
                return kauf == null ? List.of() : List.of(kauf);
            } catch (NichtGefunden e) {
                return List.of();
            }
        }
        String worum = FUELLWORT.matcher(was).replaceAll(" ");
        List<Kauf> eigene = kaeufe.suche(auftrag.ich(), Vorfilter.von(auftrag.ich()), worum);
        return eigene.isEmpty() ? kaeufe.suche(auftrag.ich(), Vorfilter.ALLE, worum) : eigene;
    }
}
