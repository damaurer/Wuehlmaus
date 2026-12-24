package io.github.damaurer.wuehlmaus.fakten;

import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart;
import io.github.damaurer.wuehlmaus.auftraege.NeuerAuftrag;
import io.github.damaurer.wuehlmaus.dokumente.Dokumentaufnahme;
import io.github.damaurer.wuehlmaus.texte.TextGelesen;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Sucht IBAN, Steuer-Identifikationsnummer und Steuernummer, sobald der ganze Text eines Dokuments feststeht.
 * Das geht sofort und ohne LLM. Danach kommt {@link Auslesen}.
 */
@Component
class Mustersuche implements Auftragsart {

    /** Steht auch in V26__fakt.sql. */
    static final String NAME = "fakten_muster";

    static final String DOKUMENT = "dokument";

    /** Dauert nur Millisekunden. Steht auch in V26__fakt.sql. */
    private static final int VORRANG = 2 * NeuerAuftrag.NORMALER_VORRANG;

    private final Fakten fakten;
    private final Dokumentaufnahme aufnahme;
    private final Auftraege auftraege;

    Mustersuche(Fakten fakten, Dokumentaufnahme aufnahme, Auftraege auftraege) {
        this.fakten = fakten;
        this.aufnahme = aufnahme;
        this.auftraege = auftraege;
    }

    @EventListener
    void beiNeuemText(TextGelesen ereignis) {
        UUID dokument = ereignis.dokument();
        fakten.fassung(dokument)
                .ifPresent(fassung -> auftraege.stelleEin(NeuerAuftrag.fuer(NAME)
                        .mitAngaben(Map.of(DOKUMENT, dokument.toString()))
                        .mitVorrang(VORRANG)
                        .fuerAltbestand(aufnahme.altbestand(dokument))
                        .nurEinmal(NAME + ":" + dokument + ":" + fassung)));
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Abschluss fuehreAus(Auftrag auftrag) {
        UUID dokument = UUID.fromString(auftrag.angaben().get(DOKUMENT));
        String fassung = fakten.fassung(dokument).orElse(null);
        List<Seite> seiten =
                fassung == null ? List.of() : fakten.seiten(dokument, fassung).orElse(List.of());
        if (seiten.isEmpty()) {
            return Abschluss.NICHTS;
        }
        List<Fakt> nummern = Muster.in(seiten);
        NeuerAuftrag auslesen = Auslesen.beginne(dokument, fassung, aufnahme.altbestand(dokument));
        return () -> {
            if (fakten.speichere(dokument, fassung, nummern, Map.of())) {
                auftraege.stelleEin(auslesen);
            }
        };
    }
}
