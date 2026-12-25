package io.github.damaurer.wuehlmaus.assistent;

import static java.util.stream.Collectors.toMap;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Aendern;
import io.github.damaurer.wuehlmaus.dokumente.Notizaktionen;
import io.github.damaurer.wuehlmaus.dokumente.Verschieben.Besitz;
import io.github.damaurer.wuehlmaus.personen.Konten;
import io.github.damaurer.wuehlmaus.personen.Konten.Mitglied;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Merkt sich etwas, zu dem es kein Dokument gibt. */
@Component
class NotizAnlegen implements Aendern {

    private static final String BEISPIEL = "Merke dir: Der Fahrzeugbrief liegt im Tresor.";

    private final Notizaktionen.Anlegen anlegen;
    private final Konten konten;

    NotizAnlegen(Notizaktionen.Anlegen anlegen, Konten konten) {
        this.anlegen = anlegen;
        this.konten = konten;
    }

    @Override
    public List<String> beispiele() {
        return List.of(
                BEISPIEL,
                "Merke dir, dass die Ersatzschlüssel bei Familie Muster liegen",
                "Kannst du dir bitte merken, dass der Heizungsmonteur im Mai kommt?",
                "Notiere: Zählerstand Strom 48211",
                "Neue Notiz: Schornsteinfeger klingelt immer zweimal");
    }

    /** Hinter „Merke dir“ kann alles stehen, auch etwas, das für sich ein anderer Auftrag wäre. */
    @Override
    public boolean gehtVor() {
        return true;
    }

    @Override
    public @Nullable Vorbereitung bereiteVor(Auftrag auftrag) {
        Notizauftrag wunsch = Notizauftrag.aus(auftrag.wortlaut());
        if (wunsch == null) {
            return null;
        }
        if (wunsch.text().isEmpty()) {
            return nurText(Text.von("chat.notiz.was", "beispiel", BEISPIEL));
        }
        if (wunsch.text().contains(Passwortfilter.ERSATZ)) {
            return nurText(Text.von("chat.notiz.passwort"));
        }
        String text = wunsch.text();
        Mitglied ich = konten.mitglieder().stream()
                .filter(mitglied -> mitglied.id().equals(auftrag.ich()))
                .findFirst()
                .orElseThrow();
        Besitz besitz = new Besitz(ich.id());
        Text name = wortlaut(ich.name());
        if (wunsch.fuer() != null) {
            String fuer = wunsch.fuer().toLowerCase(Locale.GERMAN);
            Map<UUID, String> namen = konten.mitglieder().stream().collect(toMap(Mitglied::id, Mitglied::name));
            UUID person = Ortsangabe.namen(namen).get(fuer);
            if (fuer.matches("uns(?: alle)?|alle")) {
                besitz = new Besitz(null);
                name = Text.von("dokument.alleGemeinsam");
            } else if (person != null) {
                besitz = new Besitz(person);
                name = wortlaut(namen.get(person));
            } else if (!fuer.matches("mich|mir")) {
                text = wunsch.samtFuer();
            }
        }
        try {
            return new Vorbereitung(Text.von("chat.vorbereitet"), anlegen.plane(text, besitz, name), List.of());
        } catch (Abgelehnt e) {
            return nurText(e.text());
        }
    }

    private static Text wortlaut(String name) {
        return Text.von("allgemein.wortlaut", "text", name);
    }

    private static Vorbereitung nurText(Text text) {
        return new Vorbereitung(text, null, List.of());
    }
}
