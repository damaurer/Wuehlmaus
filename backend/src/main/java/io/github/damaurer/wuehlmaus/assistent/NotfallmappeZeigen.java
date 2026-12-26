package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Lesen;
import io.github.damaurer.wuehlmaus.notfall.Notfallmappen;
import io.github.damaurer.wuehlmaus.notfall.Notfallmappen.Notfallmappe;
import io.github.damaurer.wuehlmaus.notfall.Notfallthema;
import java.util.List;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Sagt, was in der eigenen Notfallmappe steht. Einrichten und ändern lässt sie sich nur auf ihrer Seite. */
@Component
class NotfallmappeZeigen implements Lesen {

    private static final String MAPPE = "(?:(?:die|meine|unsere|eine) )?notfallmappe";

    private static final List<Pattern> ZEIGEN = Auftrag.muster(
            Auftrag.BITTE + "(?:öffne|zeige?|drucke?|erstelle?)(?: mir| uns)?(?: bitte)? " + MAPPE + "(?: an| aus)?",
            Auftrag.BITTE + MAPPE + " (?:öffnen|zeigen|anzeigen|drucken|ausdrucken|einrichten|erstellen|ändern)",
            Auftrag.BITTE + "richte?(?: mir| uns)?(?: bitte)? " + MAPPE + " ein",
            "was (?:ist|steht|liegt) (?:alles |schon )?in (?:der|meiner|unserer) notfallmappe",
            "ist (?:die|meine|unsere) notfallmappe (?:vollständig|fertig|eingerichtet)",
            MAPPE);

    private final Notfallmappen mappen;

    NotfallmappeZeigen(Notfallmappen mappen) {
        this.mappen = mappen;
    }

    @Override
    public List<String> beispiele() {
        return List.of(
                "Zeig mir die Notfallmappe",
                "Was steht in meiner Notfallmappe?",
                "Ich möchte eine Notfallmappe einrichten",
                "Drucke bitte die Notfallmappe",
                "Ist meine Notfallmappe vollständig?");
    }

    @Override
    public @Nullable Auskunft lies(Auftrag auftrag) {
        if (!auftrag.passtZu(ZEIGEN)) {
            return null;
        }
        Notfallmappe mappe = mappen.zeige(auftrag.ich());
        return new Auskunft(
                mappe.eingerichtet() ? inhalt(mappe) : Text.von("chat.notfall.keine"),
                List.of(),
                List.of(),
                Sprungziel.NOTFALLMAPPE);
    }

    private static Text inhalt(Notfallmappe mappe) {
        Text offen = Text.von(
                "chat.notfall.offen",
                "vorschlaege",
                mappe.vorschlaege().size(),
                "zurueckgehalten",
                mappe.zurueckgehaltene().size());
        return mappe.anzahl() == 0
                ? Text.von("chat.notfall.leer").dann(offen)
                : Text.von(
                        "chat.notfall.inhalt",
                        "zeilen",
                        mappe.themen().stream()
                                .map(liste -> Text.von(
                                        "chat.notfall.thema",
                                        "thema",
                                        name(liste.thema()),
                                        "anzahl",
                                        liste.eintraege().size()))
                                .toList(),
                        "offen",
                        offen);
    }

    private static Text name(Notfallthema thema) {
        return switch (thema) {
            case KONTEN -> Text.von("notfall.thema.KONTEN");
            case VERSICHERUNGEN -> Text.von("notfall.thema.VERSICHERUNGEN");
            case VOLLMACHTEN -> Text.von("notfall.thema.VOLLMACHTEN");
            case VERTRAEGE -> Text.von("notfall.thema.VERTRAEGE");
            case WICHTIGES -> Text.von("notfall.thema.WICHTIGES");
        };
    }
}
