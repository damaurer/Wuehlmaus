package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Lesen;
import io.github.damaurer.wuehlmaus.einlesen.Quellen;
import io.github.damaurer.wuehlmaus.einlesen.Quellen.Quelle;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Sagt, woher Dokumente kommen und ob dort alles läuft. „Quellen“ einer Antwort sind etwas anderes. */
@Component
class QuellenZeigen implements Lesen {

    private static final int HOECHSTENS = 10;

    private static final String DOKUMENTE = "(?:die |neue |meine |unsere |deine )*(?:dokumente|dateien)";
    private static final String ORDNER = "(?:quellen|(?:überwachten )?ordner)";

    private static final List<Pattern> MUSTER = Auftrag.muster(
            "welche quellen (?:gibt es|hast du|kennst du|sind (?:an|eingeschaltet|eingerichtet|aktiv))",
            "welche " + ORDNER + " (?:überwachst du|werden (?:gerade )?überwacht)",
            "woher (?:kommen|bekommst du|holst du|nimmst du) " + DOKUMENTE,
            Auftrag.BITTE + "(?:zeige?|öffne)(?: mir)?(?: bitte)? (?:die |alle )?überwachten ordner(?: an)?",
            "(?:laufen|funktionieren) (?:alle |die )*(?:quellen|überwachten ordner)(?: noch)?");

    private final Quellen quellen;

    QuellenZeigen(Quellen quellen) {
        this.quellen = quellen;
    }

    @Override
    public List<String> beispiele() {
        return List.of(
                "Welche Quellen gibt es?",
                "Woher kommen neue Dokumente?",
                "Welche Ordner überwachst du?",
                "Zeig mir die überwachten Ordner",
                "Laufen alle Quellen?");
    }

    @Override
    public @Nullable Auskunft lies(Auftrag auftrag) {
        return auftrag.passtZu(MUSTER)
                ? new Auskunft(text(quellen.alle(auftrag.ich())), List.of(), List.of(), Sprungziel.QUELLEN)
                : null;
    }

    static Text text(List<Quelle> alle) {
        List<Text> saetze = new ArrayList<>();
        alle.stream().limit(HOECHSTENS).map(QuellenZeigen::satz).forEach(saetze::add);
        if (alle.size() > HOECHSTENS) {
            saetze.add(Text.von("chat.quellen.weitere", "anzahl", alle.size() - HOECHSTENS));
        }
        return Text.von("chat.quellen.stand", "saetze", saetze);
    }

    private static Text satz(Quelle quelle) {
        if (!quelle.aktiv()) {
            return Text.von("chat.quellen.abgeschaltet", "name", quelle.name());
        }
        return quelle.problem() == null
                ? Text.von("chat.quellen.laeuft", "name", quelle.name(), "neu", quelle.neu())
                : Text.von("chat.quellen.gestoert", "name", quelle.name(), "problem", quelle.problem());
    }
}
