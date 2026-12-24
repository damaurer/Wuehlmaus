package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Fragedeutung.Suchauftrag;
import io.github.damaurer.wuehlmaus.assistent.Fragedeutung.Vorher;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Auskunft;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Fund;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Gesucht;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Beantwortet Fragen nach einer Nummer aus den gespeicherten Fakten, ohne Suche und ohne LLM. Im Zweifel tut
 * sie das nicht, dann sucht die App in den Dokumenten.
 */
@Component
class Sofortantwort {

    /**
     * @param text der Satz zu den Werten
     * @param weitere erscheinen nur auf Wunsch
     * @param dahinter nicht zu sehen, aber der Text sagt etwas darüber. Meistens leer
     */
    record Ergebnis(Suchauftrag auftrag, Text text, List<Fund> antwort, List<Fund> weitere, List<Fund> dahinter) {

        Ergebnis(Suchauftrag auftrag, Text text, List<Fund> antwort, List<Fund> weitere) {
            this(auftrag, text, antwort, weitere, List.of());
        }
    }

    private static final Pattern MEIN = Pattern.compile("(?iu)(?<!\\p{L})mein");

    private final Grundlagen grundlagen;
    private final Faktenauskunft fakten;

    Sofortantwort(Grundlagen grundlagen, Faktenauskunft fakten) {
        this.grundlagen = grundlagen;
        this.fakten = fakten;
    }

    /**
     * @param vorige woran die Frage anknüpfen könnte, fehlt am Anfang eines Gesprächs
     * @return {@code null}, wenn nach etwas anderem gefragt ist oder nichts Passendes gespeichert ist
     */
    @Nullable
    Ergebnis zu(UUID ich, String frage, @Nullable UUID vorige) {
        Fragedeutung deutung = grundlagen.deutung(ich);
        Vorher vorher = vorige == null ? null : grundlagen.vorher(vorige);
        Suchauftrag auftrag;
        Faktfrage gefragt;
        if (vorher != null && Faktfrage.willAeltere(frage)) {
            auftrag = new Suchauftrag(vorher.text(), vorher.bei(), Set.of(), true);
            gefragt = Faktfrage.aus(deutung.ohneNamen(auftrag));
            gefragt = gefragt == null ? null : gefragt.nachAelteren();
        } else {
            auftrag = grundlagen.deute(deutung, frage, vorher);
            gefragt = auftrag == null ? null : Faktfrage.aus(deutung.ohneNamen(auftrag));
        }
        // Mit einem Jahr ist nicht der Wert gemeint, der heute gilt.
        if (auftrag == null || gefragt == null || !auftrag.jahre().isEmpty()) {
            return null;
        }
        Gesucht gesucht = gesucht(ich, gefragt, auftrag, frage);
        Auskunft auskunft = auskunft(ich, gefragt, gesucht);
        List<Fund> aktuelle = auskunft.aktuelle();
        List<Fund> weitere = auskunft.weitere();
        if (aktuelle.isEmpty()) {
            // Das LLM fände die Nummer im Dokument und hielte sie wieder für die gesuchte.
            List<Fund> umgehaengte = nurVon(gefragt, fakten.umgehaengte(ich, gesucht));
            return umgehaengte.isEmpty()
                    ? null
                    : new Ergebnis(
                            auftrag,
                            Text.von("chat.fakt.gehoertAnderen"),
                            List.of(),
                            List.of(),
                            umgehaengte.subList(0, 1));
        }
        if (!gefragt.aeltere()) {
            Text text = Text.von("chat.fakt.gefunden", "werte", aktuelle.size(), "weitere", weitere.size());
            return new Ergebnis(auftrag, text, aktuelle, weitere);
        }
        return weitere.isEmpty()
                ? new Ergebnis(auftrag, Text.von("chat.fakt.keineAelteren"), aktuelle, List.of())
                : new Ergebnis(auftrag, Text.von("chat.fakt.aeltere", "werte", weitere.size()), weitere, aktuelle);
    }

    private static Gesucht gesucht(UUID ich, Faktfrage gefragt, Suchauftrag auftrag, String frage) {
        boolean nurEigene = MEIN.matcher(auftrag.text() + " " + frage).find()
                || !auftrag.bei().isEmpty() && !auftrag.bei().equals(Set.of(ich));
        boolean auchGemeinsame = switch (gefragt.art()) {
            // Sie gehört immer genau einer Person. Steht nicht fest, wem, wäre es Raten.
            case STEUER_ID -> false;
            // Ein gemeinsames Dokument sagt nicht, um wessen Nummer es geht, etwa beim Ausweis eines Kindes.
            case NUMMER -> !nurEigene;
            default -> true;
        };
        return new Gesucht(gefragt.art(), gefragt.bezeichnung(), auftrag.bei(), auchGemeinsame);
    }

    private Auskunft auskunft(UUID ich, Faktfrage gefragt, Gesucht gesucht) {
        Auskunft auskunft = fakten.schlageNach(ich, gesucht);
        return new Auskunft(nurVon(gefragt, auskunft.aktuelle()), nurVon(gefragt, auskunft.weitere()));
    }

    private static List<Fund> nurVon(Faktfrage gefragt, List<Fund> funde) {
        return gefragt.absender().isEmpty()
                ? funde
                : funde.stream()
                        .filter(fund -> gefragt.passtZu(fund.dokument().absender()))
                        .toList();
    }
}
