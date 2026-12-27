package io.github.damaurer.wuehlmaus.einordnung;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart;
import io.github.damaurer.wuehlmaus.auftraege.NeuerAuftrag;
import io.github.damaurer.wuehlmaus.dokumente.Zuordnungen;
import io.github.damaurer.wuehlmaus.modelle.Ersatzbetrieb;
import io.github.damaurer.wuehlmaus.modelle.LlmNichtBereit;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Lässt das eingestellte LLM nachprüfen, was das Ersatzmodell eingeordnet hat. Der Auftrag entsteht gleich mit
 * dessen Einordnung und wartet, bis das LLM da ist.
 */
@Component
class Nachpruefung implements Auftragsart {

    static final String NAME = "einordnung_nachpruefen";

    /** Nach dem Einordnen, aber vor den Fakten. */
    private static final int VORRANG = Einordnung.VORRANG + NeuerAuftrag.NORMALER_VORRANG / 2;

    private final Einordnung einordnung;
    private final Zuordnungen zuordnungen;
    private final Ersatzbetrieb modelle;

    Nachpruefung(Einordnung einordnung, Zuordnungen zuordnungen, Ersatzbetrieb modelle) {
        this.einordnung = einordnung;
        this.zuordnungen = zuordnungen;
        this.modelle = modelle;
    }

    static NeuerAuftrag zu(UUID dokument, boolean altbestand) {
        return NeuerAuftrag.fuer(NAME)
                .mitAngaben(Map.of(Einordnung.DOKUMENT, dokument.toString()))
                .mitVorrang(VORRANG)
                .fuerAltbestand(altbestand);
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Text bezeichnung() {
        return Text.von("auftrag.art.einordnungNachpruefen");
    }

    @Override
    public boolean brauchtLlm() {
        return true;
    }

    @Override
    public Abschluss fuehreAus(Auftrag auftrag) throws LlmNichtBereit {
        UUID dokument = Einordnung.dokument(auftrag);
        if (!zuordnungen.brauchtNachpruefung(dokument)) {
            return Abschluss.NICHTS;
        }
        Ersatzbetrieb.Modellwahl modell = modelle.waehle();
        if (modell.ersatz()) {
            throw new IllegalStateException("Das LLM ist gerade wieder ausgefallen");
        }
        return einordnung
                .schlageVor(dokument, auftrag.versuch(), modell)
                .<Abschluss>map(vorschlag -> () -> zuordnungen.pruefeNach(dokument, vorschlag))
                .orElse(Abschluss.NICHTS);
    }
}
