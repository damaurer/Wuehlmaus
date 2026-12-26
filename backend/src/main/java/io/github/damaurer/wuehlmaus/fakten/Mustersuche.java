package io.github.damaurer.wuehlmaus.fakten;

import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart;
import io.github.damaurer.wuehlmaus.auftraege.NeuerAuftrag;
import io.github.damaurer.wuehlmaus.dokumente.Dokumentaufnahme;
import io.github.damaurer.wuehlmaus.fakten.Pruefung.Ergebnis;
import io.github.damaurer.wuehlmaus.texte.Kontoexporte;
import io.github.damaurer.wuehlmaus.texte.TextGelesen;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Sucht IBAN, Steuer-Identifikationsnummer, Steuernummer, {@link Bescheiddatum} und Angaben zu Verträgen, sobald der ganze
 * Text eines Dokuments feststeht, und übernimmt die Daten einer E-Rechnung. Das geht sofort und ohne LLM. Danach kommt {@link Auslesen}.
 */
@Component
class Mustersuche implements Auftragsart {

    /** Steht auch in V26__fakt.sql. */
    static final String NAME = "fakten_muster";

    static final String DOKUMENT = "dokument";

    /** Danach liest das LLM das Dokument nicht noch einmal. Steht auch in V52__einspruchsfrist.sql und
     * V53__vertrag.sql. */
    private static final String NUR_MUSTER = "nur_muster";

    /** Dauert nur Millisekunden. Steht auch in V26__fakt.sql. */
    private static final int VORRANG = 2 * NeuerAuftrag.NORMALER_VORRANG;

    private final Fakten fakten;
    private final Rechnungsfakten rechnungsfakten;
    private final Kontoexporte kontoexporte;
    private final Dokumentaufnahme aufnahme;
    private final Auftraege auftraege;

    Mustersuche(
            Fakten fakten,
            Rechnungsfakten rechnungsfakten,
            Kontoexporte kontoexporte,
            Dokumentaufnahme aufnahme,
            Auftraege auftraege) {
        this.fakten = fakten;
        this.rechnungsfakten = rechnungsfakten;
        this.kontoexporte = kontoexporte;
        this.aufnahme = aufnahme;
        this.auftraege = auftraege;
    }

    @EventListener
    void beiNeuemText(TextGelesen ereignis) {
        UUID dokument = ereignis.dokument();
        // Kontobewegungen nennen hunderte fremde Konten und Beträge. Was sie bedeuten, weiß das Modul kontobewegungen.
        if (kontoexporte.istEiner(dokument)) {
            return;
        }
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
        Ergebnis rechnung = rechnungsfakten.zu(dokument);
        // Die Daten der Rechnung zuerst. Was die Muster noch einmal finden, übergeht die Datenbank.
        List<Fakt> alle = Stream.of(
                        rechnung.fakten(), Muster.in(seiten), Bescheiddatum.in(seiten), Vertragsmuster.in(seiten))
                .flatMap(List::stream)
                .toList();
        boolean mehrZuLesen = !auftrag.angaben().containsKey(NUR_MUSTER)
                && !rechnungsfakten.ohneAnsicht(dokument, seiten).isEmpty();
        NeuerAuftrag auslesen = Auslesen.beginne(dokument, fassung, aufnahme.altbestand(dokument));
        return () -> {
            if (fakten.speichere(dokument, fassung, alle, rechnung.zugehoerigkeit()) && mehrZuLesen) {
                auftraege.stelleEin(auslesen);
            }
        };
    }
}
