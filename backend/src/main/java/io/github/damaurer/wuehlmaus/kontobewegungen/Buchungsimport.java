package io.github.damaurer.wuehlmaus.kontobewegungen;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart;
import io.github.damaurer.wuehlmaus.auftraege.NeuerAuftrag;
import io.github.damaurer.wuehlmaus.texte.Kontoexport;
import io.github.damaurer.wuehlmaus.texte.Kontoexporte;
import io.github.damaurer.wuehlmaus.texte.TextGelesen;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Übernimmt die Umsätze eines Exports als Buchungen, sobald er gelesen ist. */
@Component
class Buchungsimport implements Auftragsart {

    static final String NAME = "buchungen_einlesen";

    private static final String DOKUMENT = "dokument";

    /** Dauert nur Sekunden, und danach erst haken sich Rechnungen ab. */
    private static final int VORRANG = NeuerAuftrag.NORMALER_VORRANG;

    private final Kontoexporte exporte;
    private final Buchungen buchungen;
    private final Auftraege auftraege;

    Buchungsimport(Kontoexporte exporte, Buchungen buchungen, Auftraege auftraege) {
        this.exporte = exporte;
        this.buchungen = buchungen;
        this.auftraege = auftraege;
    }

    /** Auch wenn es keiner mehr ist, dann verschwinden seine Buchungen. */
    @EventListener
    void beiNeuemText(TextGelesen ereignis) {
        UUID dokument = ereignis.dokument();
        if (exporte.istEiner(dokument) || buchungen.gibtEsZu(dokument)) {
            stelleEin(dokument);
        }
    }

    void stelleEin(UUID dokument) {
        auftraege.stelleEin(NeuerAuftrag.fuer(NAME)
                .mitAngaben(Map.of(DOKUMENT, dokument.toString()))
                .mitVorrang(VORRANG));
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Text bezeichnung() {
        return Text.von("auftrag.art.buchungenEinlesen");
    }

    @Override
    public Abschluss fuehreAus(Auftrag auftrag) {
        UUID dokument = UUID.fromString(auftrag.angaben().get(DOKUMENT));
        Kontoexport export = exporte.zu(dokument).orElse(null);
        List<Umsatz> umsaetze = export == null ? List.of() : buchungen.umsaetze(export);
        String kopf = export == null ? "" : export.kopf();
        return () -> {
            buchungen.ersetze(dokument, kopf, umsaetze);
            if (!umsaetze.isEmpty()) {
                auftraege.stelleEin(Rechnungsabgleich.zu(dokument));
            }
        };
    }
}
