package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Aendern;
import io.github.damaurer.wuehlmaus.einlesen.Quellen;
import io.github.damaurer.wuehlmaus.einlesen.Quellen.Quelle;
import io.github.damaurer.wuehlmaus.einlesen.Quellenschaltung;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Schaltet eine Quelle an oder ab. Welche gemeint ist, sagt ihr Name. */
@Component
class QuelleSchalten implements Aendern {

    private static final String BEISPIEL = "Schalte die Quelle Eingang ab.";

    /** Fehlt das Wort „Quelle“, muss es eine mit genau diesem Namen geben. */
    private static final String WELCHE =
            "(?:(?:die |den |das |der )?(?<quelle>quelle|überwachten ordner|ordner) )?(?:die |den |das )?"
                    + "[„“”\"‚'«»]?(?<name>[^„“”\"‚'«»]{1,60}?)[„“”\"‘'«»]?";

    private static final List<Pattern> MUSTER = Auftrag.muster(
            Auftrag.KEINE_FRAGE + Auftrag.BITTE + "schalte? (?:bitte )?" + WELCHE
                    + "(?: bitte)?(?: wieder)? (?<richtung>ab|aus|an|ein)",
            Auftrag.KEINE_FRAGE + Auftrag.BITTE + WELCHE + "(?: wieder)? (?<richtung>ab|aus|an|ein)schalten");

    private final Quellen quellen;
    private final Quellenschaltung schaltung;

    QuelleSchalten(Quellen quellen, Quellenschaltung schaltung) {
        this.quellen = quellen;
        this.schaltung = schaltung;
    }

    @Override
    public List<String> beispiele() {
        return List.of(
                BEISPIEL,
                "Schalte die Quelle „Eingang“ wieder ein",
                "Kannst du die Quelle Eingang ausschalten?",
                "Schalte den Ordner Eingang aus");
    }

    @Override
    public @Nullable Vorbereitung bereiteVor(Auftrag auftrag) {
        for (Pattern muster : MUSTER) {
            Matcher treffer = muster.matcher(auftrag.text());
            if (treffer.matches()) {
                String richtung = treffer.group("richtung").toLowerCase(Locale.ROOT);
                return bereiteVor(
                        auftrag,
                        treffer.group("name").strip(),
                        "quelle".equalsIgnoreCase(treffer.group("quelle")),
                        richtung.equals("an") || richtung.equals("ein"));
            }
        }
        return null;
    }

    private @Nullable Vorbereitung bereiteVor(Auftrag auftrag, String name, boolean sicherGemeint, boolean aktiv) {
        List<Quelle> alle = quellen.alle(auftrag.ich());
        Optional<Quelle> gemeint = alle.stream()
                .filter(quelle -> quelle.name().equalsIgnoreCase(name))
                .findFirst();
        if (gemeint.isEmpty()) {
            return sicherGemeint
                    ? nurText(Text.von(
                            "chat.quelle.unbekannt",
                            "namen",
                            alle.stream().map(quelle -> "– " + quelle.name()).toList()))
                    : null;
        }
        try {
            return new Vorbereitung(
                    Text.von("chat.vorbereitet"), schaltung.plane(auftrag.ich(), gemeint.get(), aktiv), List.of());
        } catch (Abgelehnt e) {
            return nurText(e.text());
        }
    }

    private static Vorbereitung nurText(Text text) {
        return new Vorbereitung(text, null, List.of());
    }
}
