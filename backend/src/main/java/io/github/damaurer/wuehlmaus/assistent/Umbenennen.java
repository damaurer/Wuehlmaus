package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Aendern;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Titelaenderung;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Gibt einem Dokument einen neuen Titel. */
@Component
class Umbenennen implements Aendern {

    static final String VORBEREITET = "Ich habe die Änderung vorbereitet. Sie gilt erst, wenn du sie bestätigst.";

    private static final String BEISPIEL = "Benenne Dokument 12 in „Mietvertrag“ um.";

    private final Dokumente dokumente;
    private final Titelaenderung titelaenderung;

    Umbenennen(Dokumente dokumente, Titelaenderung titelaenderung) {
        this.dokumente = dokumente;
        this.titelaenderung = titelaenderung;
    }

    @Override
    public List<String> beispiele() {
        return List.of(BEISPIEL, "Ändere den Titel in Kfz-Steuer", "Kannst du den Scan 004 in Zeugnis umbenennen?");
    }

    @Override
    public @Nullable Vorbereitung bereiteVor(Auftrag auftrag) {
        Umbenennung umbenennung = Umbenennung.aus(auftrag.text());
        if (umbenennung == null) {
            return null;
        }
        var bezug = new Dokumentbezug(umbenennung.nummer(), umbenennung.bisher());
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
        if (umbenennung.neu() == null) {
            return new Vorbereitung("Wie soll das Dokument heißen? Schreib zum Beispiel: " + BEISPIEL, null, List.of());
        }
        try {
            return new Vorbereitung(VORBEREITET, titelaenderung.plane(gemeint.getFirst(), umbenennung.neu()), gemeint);
        } catch (Abgelehnt e) {
            return new Vorbereitung(e.detail(), null, gemeint);
        }
    }
}
