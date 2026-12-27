package io.github.damaurer.wuehlmaus.texte;

import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.auftraege.NeuerAuftrag;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Liest ein Dokument noch einmal, dessen Text fehlt. Nur mit {@code Zugriff.alsDienst}. */
@Component
public class Neulesen {

    private final Texte texte;
    private final Auftraege auftraege;

    Neulesen(Texte texte, Auftraege auftraege) {
        this.texte = texte;
        this.auftraege = auftraege;
    }

    /** Darf mehrfach kommen: Läuft schon ein neuer Versuch, ändert sich nichts. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void veranlasse(UUID dokument) {
        String id = dokument.toString();
        if (texte.aktuell(dokument) && !texte.wartendeSeiten(dokument).isEmpty()) {
            auftraege.versucheErneut(Scanlesung.NAME, Textgewinnung.DOKUMENT, id);
            return;
        }
        boolean verworfen = texte.verwirfStand(dokument);
        if (auftraege.versucheErneut(Textgewinnung.NAME, Textgewinnung.DOKUMENT, id) == 0 && verworfen) {
            // Darauf wartet jemand, deshalb vor allem, was von selbst gelesen wird.
            auftraege.stelleEin(Textgewinnung.fuer(dokument, false).mitVorrang(NeuerAuftrag.NORMALER_VORRANG));
        }
    }
}
