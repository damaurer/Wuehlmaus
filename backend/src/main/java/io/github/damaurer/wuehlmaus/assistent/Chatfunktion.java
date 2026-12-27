package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.aktionen.Plan;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Sprungziel.Sprungangaben;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Etwas, das sich per Nachricht erledigen lässt. Jede Bean dieses Typs steht von selbst im {@link
 * Funktionskatalog}, mehr ist für eine neue Funktion nicht nötig.
 *
 * <p>Ihre Art legt fest, was sie kann: {@link Lesen} zeigt etwas, {@link Aendern} bereitet nur eine
 * Bestätigungskarte vor, {@link Springen} führt nur an eine Stelle der App, {@link
 * Nachschlagen} bereitet nur eine Karte für die Websuche vor. Alle laufen mit den Rechten der Person und bevor Text aus Dokumenten im Spiel ist. Das LLM ruft sie nie auf.
 *
 * <p>Alle Methoden liefern {@code null}, wenn die Nachricht etwas anderes will. Im Zweifel ist das so, denn
 * dann wird daraus eine Frage an die Dokumente.
 */
sealed interface Chatfunktion {

    /**
     * Nachrichten, die genau diese Funktion meinen. Das erste zeigt die App, wenn sie nachfragt. Ein Test
     * prüft, dass keine andere Funktion sie für sich hält.
     */
    List<String> beispiele();

    /** Dann zählt keine andere, auch wenn die Nachricht ebenso zu ihr passt. Höchstens eine sagt das von sich. */
    default boolean gehtVor() {
        return false;
    }

    /**
     * @param gezeigt erscheinen als Karten
     * @param genannt stehen nur im Text. Sieht die Person eines davon nicht mehr, verschwindet er
     * @param angaben nur bei {@link Sprungziel#STEUERMAPPE} und {@link Sprungziel#SCHREIBEN}
     */
    record Auskunft(
            Text text,
            List<Dokument> gezeigt,
            List<Dokument> genannt,
            @Nullable Sprungziel sprung,
            @Nullable Sprungangaben angaben) {

        Auskunft(Text text, List<Dokument> gezeigt, List<Dokument> genannt, @Nullable Sprungziel sprung) {
            this(text, gezeigt, genannt, sprung, null);
        }
    }

    /**
     * @param plan fehlt, wenn die App nachfragt
     * @param dokumente alle, von denen im Text oder im Plan etwas steht
     */
    record Vorbereitung(Text text, @Nullable Plan<?> plan, List<Dokument> dokumente) {}

    /**
     * @param ziel fehlt, wenn es die Stelle in der App nicht gibt oder die Person dort nichts darf
     * @param angaben nur bei {@link Sprungziel#ANTWORT} und {@link Sprungziel#SCHREIBEN}
     * @param genannt wie bei {@link Auskunft}
     */
    record Hinweis(
            Text text, @Nullable Sprungziel ziel, @Nullable Sprungangaben angaben, List<Dokument> genannt) {

        Hinweis(Text text, @Nullable Sprungziel ziel) {
            this(text, ziel, null, List.of());
        }
    }

    /**
     * @param suchtext fehlt, wenn die App nachfragt
     * @param sprung nur, wenn die Websuche nicht eingerichtet ist und die Person das ändern kann
     * @param genannt wie bei {@link Auskunft}
     */
    record Websuchvorschlag(
            Text text, @Nullable String suchtext, @Nullable Sprungziel sprung, List<Dokument> genannt) {}

    non-sealed interface Lesen extends Chatfunktion {
        @Nullable
        Auskunft lies(Auftrag auftrag);
    }

    non-sealed interface Aendern extends Chatfunktion {
        /** Ändert selbst nichts. Das geschieht erst, wenn die Person die Karte bestätigt. */
        @Nullable
        Vorbereitung bereiteVor(Auftrag auftrag);
    }

    /** Für alles, was nicht in den Dokumenten steht. */
    non-sealed interface Nachschlagen extends Chatfunktion {
        /** Fragt selbst niemanden. Das geschieht erst, wenn die Person die Karte antippt. */
        @Nullable
        Websuchvorschlag schlageVor(Auftrag auftrag);
    }

    /** Für alles Heikle: Zugangsdaten, Konten, Gruppen, Ablage, Sicherung. */
    non-sealed interface Springen extends Chatfunktion {
        @Nullable
        Hinweis zeigeWeg(Auftrag auftrag);
    }
}
