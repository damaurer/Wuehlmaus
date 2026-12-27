package io.github.damaurer.wuehlmaus.suche;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart;
import io.github.damaurer.wuehlmaus.auftraege.NeuerAuftrag;
import io.github.damaurer.wuehlmaus.dokumente.Dokumentaufnahme;
import io.github.damaurer.wuehlmaus.texte.TextGelesen;
import java.util.Map;
import java.util.OptionalInt;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Teilt neuen Text in Abschnitte. Danach findet ihn die Suche nach dem Wortlaut, auch ohne Vektoren. */
@Component
class Abschnittsbildung implements Auftragsart {

    static final String NAME = "abschnitte_bilden";
    private static final String DOKUMENT = "dokument";

    /** Geht schnell, deshalb vor dem Lesen weiterer Dokumente. */
    private static final int VORRANG = 2 * NeuerAuftrag.NORMALER_VORRANG;

    private final Abschnitte abschnitte;
    private final Suchindex suchindex;
    private final Dokumentaufnahme aufnahme;
    private final Auftraege auftraege;

    Abschnittsbildung(Abschnitte abschnitte, Suchindex suchindex, Dokumentaufnahme aufnahme, Auftraege auftraege) {
        this.abschnitte = abschnitte;
        this.suchindex = suchindex;
        this.aufnahme = aufnahme;
        this.auftraege = auftraege;
    }

    @EventListener
    void beiNeuemText(TextGelesen ereignis) {
        auftraege.stelleEin(NeuerAuftrag.fuer(NAME)
                .mitAngaben(Map.of(DOKUMENT, ereignis.dokument().toString()))
                .mitVorrang(VORRANG)
                .fuerAltbestand(aufnahme.altbestand(ereignis.dokument())));
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Text bezeichnung() {
        return Text.von("auftrag.art.abschnitteBilden");
    }

    /** Speichert Schritt für Schritt. Nach einem Abbruch geht es bei den Seiten weiter, die noch fehlen. */
    @Override
    public Abschluss fuehreAus(Auftrag auftrag) throws InterruptedException {
        UUID dokument = UUID.fromString(auftrag.angaben().get(DOKUMENT));
        OptionalInt letzte = OptionalInt.of(0);
        while (letzte.isPresent()) {
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
            letzte = abschnitte.bilde(dokument, letzte.getAsInt());
        }
        return suchindex::stosseAn;
    }
}
