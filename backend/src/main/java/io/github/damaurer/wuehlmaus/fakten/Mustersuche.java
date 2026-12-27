package io.github.damaurer.wuehlmaus.fakten;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart;
import io.github.damaurer.wuehlmaus.auftraege.NeuerAuftrag;
import io.github.damaurer.wuehlmaus.dokumente.Dokumentaufnahme;
import io.github.damaurer.wuehlmaus.einordnung.Haushalt;
import io.github.damaurer.wuehlmaus.fakten.Fakt.Zugehoerigkeit;
import io.github.damaurer.wuehlmaus.fakten.Pruefung.Ergebnis;
import io.github.damaurer.wuehlmaus.texte.Kontoexporte;
import io.github.damaurer.wuehlmaus.texte.TextGelesen;
import java.time.Clock;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Sucht IBAN, Steuer-Identifikationsnummer, Steuernummer, {@link Bescheiddatum}, Angaben zu Verträgen und
 * {@link Personenangaben}, sobald der ganze Text eines Dokuments feststeht, und übernimmt die Daten einer E-Rechnung. Das geht sofort und ohne LLM. Danach kommt {@link Auslesen}.
 */
@Component
class Mustersuche implements Auftragsart {

    /** Steht auch in V26__fakt.sql. */
    static final String NAME = "fakten_muster";

    static final String DOKUMENT = "dokument";

    /** Danach liest das LLM das Dokument nicht noch einmal. Steht auch in V52__einspruchsfrist.sql,
     * V53__vertrag.sql und V59__stammdatum.sql. */
    private static final String NUR_MUSTER = "nur_muster";

    /** Dauert nur Millisekunden. Steht auch in V26__fakt.sql. */
    private static final int VORRANG = 2 * NeuerAuftrag.NORMALER_VORRANG;

    private final Fakten fakten;
    private final Rechnungsfakten rechnungsfakten;
    private final Kontoexporte kontoexporte;
    private final Dokumentaufnahme aufnahme;
    private final Auftraege auftraege;
    private final JdbcClient jdbc;
    private final Clock uhr;

    Mustersuche(
            Fakten fakten,
            Rechnungsfakten rechnungsfakten,
            Kontoexporte kontoexporte,
            Dokumentaufnahme aufnahme,
            Auftraege auftraege,
            JdbcClient jdbc,
            Clock uhr) {
        this.fakten = fakten;
        this.rechnungsfakten = rechnungsfakten;
        this.kontoexporte = kontoexporte;
        this.aufnahme = aufnahme;
        this.auftraege = auftraege;
        this.jdbc = jdbc;
        this.uhr = uhr;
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
    public Text bezeichnung() {
        return Text.von("auftrag.art.faktenMuster");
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
        Haushalt haushalt = new Haushalt(jdbc.sql("select id, name from person order by id")
                .query(Haushalt.Person.class)
                .list());
        Ergebnis person = Personenangaben.in(seiten, haushalt, LocalDate.now(uhr));
        Map<Fakt, Zugehoerigkeit> wem = new HashMap<>(rechnung.zugehoerigkeit());
        wem.putAll(person.zugehoerigkeit());
        // Die Daten der Rechnung zuerst. Was die Muster noch einmal finden, übergeht die Datenbank.
        List<Fakt> alle = Stream.of(
                        rechnung.fakten(),
                        Muster.in(seiten),
                        Bescheiddatum.in(seiten),
                        Vertragsmuster.in(seiten),
                        person.fakten())
                .flatMap(List::stream)
                .toList();
        boolean mehrZuLesen = !auftrag.angaben().containsKey(NUR_MUSTER)
                && !rechnungsfakten.ohneAnsicht(dokument, seiten).isEmpty();
        NeuerAuftrag auslesen = Auslesen.beginne(dokument, fassung, aufnahme.altbestand(dokument));
        return () -> {
            if (fakten.speichere(dokument, fassung, alle, wem) && mehrZuLesen) {
                auftraege.stelleEin(auslesen);
            }
        };
    }
}
