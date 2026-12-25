package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Lesen;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.fakten.Fristen;
import io.github.damaurer.wuehlmaus.fakten.Fristen.Frist;
import io.github.damaurer.wuehlmaus.fakten.Fristen.Fristart;
import io.github.damaurer.wuehlmaus.fakten.Fristen.Fristenliste;
import java.util.List;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Nennt die nächsten Fristen aus den eigenen Dokumenten, auf Wunsch nur Rechnungen oder Kündigungstage. */
@Component
class FristenZeigen implements Lesen {

    /** Die übrigen stehen im Überblick. */
    private static final int GENANNT_HOECHSTENS = 5;

    private static final String BALD =
            "(?: (?:denn|noch|alles|jetzt|gerade|heute|bald|demnächst|als nächstes|in nächster zeit|bei mir|so))*";

    private static final String ZEIGE = Auftrag.BITTE + "(?:öffne|zeige?|nenne?)(?: mir| uns)?(?: bitte)? ";

    /**
     * @param art {@code null} für alle
     * @param nichts wenn es keine gibt
     */
    private record Wunsch(List<Pattern> muster, @Nullable Fristart art, Text nichts, Sprungziel ziel) {}

    private static final List<Wunsch> WUENSCHE = List.of(
            new Wunsch(
                    Auftrag.muster(
                            "was steht" + BALD + " an",
                            "welche fristen (?:stehen|laufen|enden|habe ich|haben wir|gibt es|sind)" + BALD
                                    + "(?: an| ab| offen)?",
                            "(?:gibt es|habe ich|haben wir)" + BALD + " (?:offene |nahe )?fristen" + BALD,
                            ZEIGE
                                    + "(?:(?:den|meinen) überblick|(?:(?:die|meine|alle) )?(?:nächsten |offenen )?fristen)"
                                    + "(?: an)?"),
                    null,
                    Text.von("chat.fristen.nichts"),
                    Sprungziel.UEBERBLICK),
            new Wunsch(
                    Auftrag.muster(
                            "welche rechnungen (?:sind|werden)" + BALD + " (?:offen|fällig|zu bezahlen|zu zahlen)",
                            "welche rechnungen (?:muss|müssen) (?:ich|wir)" + BALD
                                    + " (?:bezahlen|zahlen|begleichen|überweisen)",
                            "(?:gibt es|habe ich|haben wir)" + BALD + " (?:offene|fällige) rechnungen" + BALD,
                            ZEIGE + "(?:(?:die|meine|alle) )?(?:offenen?|fälligen?) rechnungen(?: an)?"),
                    Fristart.ZAHLUNG,
                    Text.von("chat.fristen.keineRechnung"),
                    Sprungziel.RECHNUNGEN),
            new Wunsch(
                    Auftrag.muster(
                            "welche verträge (?:kann|muss|sollte|könnte|können|müssen|sollten) (?:ich|wir)" + BALD
                                    + " kündigen",
                            ZEIGE + "(?:(?:die|meine|alle) )?(?:nächsten )?(?:kündigungstage|kündigungsfristen)"
                                    + "(?: an)?"),
                    Fristart.KUENDIGUNG,
                    Text.von("chat.fristen.keineKuendigung"),
                    Sprungziel.KUENDIGUNGEN));

    private final Fristen fristen;

    FristenZeigen(Fristen fristen) {
        this.fristen = fristen;
    }

    @Override
    public List<String> beispiele() {
        return List.of(
                "Was steht demnächst an?",
                "Welche Fristen laufen bald ab?",
                "Habe ich noch offene Fristen?",
                "Öffne den Überblick",
                "Zeig mir die nächsten Fristen",
                "Welche Rechnungen sind noch offen?",
                "Welche Rechnungen muss ich noch bezahlen?",
                "Zeig mir die offenen Rechnungen",
                "Welche Verträge kann ich bald kündigen?",
                "Zeig mir die Kündigungsfristen");
    }

    @Override
    public @Nullable Auskunft lies(Auftrag auftrag) {
        Wunsch wunsch = WUENSCHE.stream()
                .filter(einer -> auftrag.passtZu(einer.muster()))
                .findFirst()
                .orElse(null);
        if (wunsch == null) {
            return null;
        }
        Fristenliste liste = fristen.liste(auftrag.ich(), Vorfilter.von(auftrag.ich()), wunsch.art());
        if (liste.anzahl() == 0) {
            return new Auskunft(wunsch.nichts(), List.of(), List.of(), wunsch.ziel());
        }
        List<Frist> genannt = liste.erste(GENANNT_HOECHSTENS).fristen();
        Text text = Text.von(
                "chat.fristen.liste",
                "art",
                wunsch.art() == null ? Fristart.SONSTIGE.name() : wunsch.art().name(),
                "anzahl",
                liste.anzahl(),
                "gezeigt",
                genannt.size(),
                "fristen",
                genannt.stream().map(FristenZeigen::zeile).toList());
        List<Dokument> dokumente =
                genannt.stream().map(Frist::dokument).distinct().toList();
        return new Auskunft(text, dokumente, List.of(), wunsch.ziel());
    }

    private static Text zeile(Frist frist) {
        return Text.von(
                "chat.fristen.zeile",
                "nummer",
                Long.toString(frist.dokument().nummer()),
                "titel",
                frist.dokument().titel(),
                "was",
                frist.angabe().was(),
                "wert",
                frist.angabe().wert(),
                "vorbei",
                Boolean.toString(frist.tage() < 0));
    }
}
