package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Lesen;
import io.github.damaurer.wuehlmaus.einlesen.Einlesestand;
import io.github.damaurer.wuehlmaus.einlesen.Einlesestand.Stand;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Sagt, wie weit das Einlesen ist. Es zählt nur, was die Person sehen darf. */
@Component
class EinlesestandZeigen implements Lesen {

    private static final String DOKUMENTE = "(?:meine |unsere |die )?(?:dokumente|dateien)";
    private static final String GELESEN = "(?:ein|aus)?gelesen(?: worden)?";

    private static final List<Pattern> MUSTER = Auftrag.muster(
            "wie (?:weit |läuft |ist |steht es (?:um|mit) )+(?:das |dem )?einlesen.*",
            "(?:läuft|ist) das einlesen .*(?:noch|schon|fertig|abgeschlossen|durch).*|läuft das einlesen",
            "(?:.* )?stand (?:des einlesens|vom einlesen|beim einlesen).*",
            "wie viele " + DOKUMENTE + " (?:sind|wurden|hast du|warten) (?:.* )?" + GELESEN,
            "(?:sind|hast du|wurden) (?:schon |jetzt |inzwischen )?alle " + DOKUMENTE + " (?:.* )?" + GELESEN,
            "(?:welche|gibt es|wie viele) " + DOKUMENTE
                    + " .*(?:nicht (?:lesbar|(?:ein|aus)?gelesen|gelesen werden)|unlesbar).*");

    private final Einlesestand einlesestand;

    EinlesestandZeigen(Einlesestand einlesestand) {
        this.einlesestand = einlesestand;
    }

    @Override
    public List<String> beispiele() {
        return List.of(
                "Wie weit ist das Einlesen?",
                "Zeig mir den Stand des Einlesens",
                "Läuft das Einlesen noch?",
                "Sind schon alle Dokumente eingelesen?",
                "Wie viele Dokumente sind schon gelesen?",
                "Welche Dateien konnten nicht gelesen werden?");
    }

    @Override
    public @Nullable Auskunft lies(Auftrag auftrag) {
        return auftrag.passtZu(MUSTER)
                ? new Auskunft(text(einlesestand.stand()), List.of(), List.of(), Sprungziel.EINLESESTAND)
                : null;
    }

    static String text(Stand stand) {
        if (stand.gefunden() == 0) {
            return "Es ist noch kein Dokument da, das ich lesen könnte.";
        }
        if (stand.gelesen() == stand.gefunden()) {
            return stand.gefunden() == 1
                    ? "Das einzige Dokument ist gelesen."
                    : "Alle " + zahl(stand.gefunden()) + " Dokumente sind gelesen.";
        }
        StringBuilder text = new StringBuilder(
                stand.gefunden() == 1
                        ? "Es gibt ein Dokument."
                        : "Von " + zahl(stand.gefunden()) + " Dokumenten " + (stand.gelesen() == 1 ? "ist " : "sind ")
                                + zahl(stand.gelesen()) + " gelesen.");
        satz(text, stand.wartend(), "wartet noch", "warten noch");
        satz(text, stand.gescheitert(), "ließ sich nicht lesen", "ließen sich nicht lesen");
        satz(
                text,
                stand.vonHand(),
                "ist nicht lesbar, hat aber Titel und Kategorie von Hand",
                "sind nicht lesbar, haben aber Titel und Kategorie von Hand");
        return text.toString();
    }

    private static void satz(StringBuilder text, long anzahl, String eines, String mehrere) {
        if (anzahl > 0) {
            text.append(' ')
                    .append(anzahl == 1 ? "Eines " + eines : zahl(anzahl) + " " + mehrere)
                    .append('.');
        }
    }

    private static String zahl(long anzahl) {
        return String.format(Locale.GERMANY, "%,d", anzahl);
    }
}
