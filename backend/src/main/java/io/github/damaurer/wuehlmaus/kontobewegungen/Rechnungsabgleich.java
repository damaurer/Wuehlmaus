package io.github.damaurer.wuehlmaus.kontobewegungen;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart;
import io.github.damaurer.wuehlmaus.auftraege.NeuerAuftrag;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.fakten.FaktenGelesen;
import io.github.damaurer.wuehlmaus.kontobewegungen.Zahlungsabgleich.Treffer;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Hakt Rechnungen ab, deren Bezahlung im Kontoauszug steht: nach jedem Export, nach jeder neuen Rechnung und einmal am
 * Tag, denn dass ein Dokument eine Rechnung ist, stellt sich manchmal erst später heraus.
 */
@Component
class Rechnungsabgleich implements Auftragsart {

    static final String NAME = "rechnungen_abgleichen";

    private static final String DOKUMENT = "dokument";

    private final Zahlungsabgleich abgleich;
    private final Zahlungszuordnungen zuordnungen;
    private final Auftraege auftraege;
    private final JdbcClient jdbc;

    Rechnungsabgleich(
            Zahlungsabgleich abgleich, Zahlungszuordnungen zuordnungen, Auftraege auftraege, JdbcClient jdbc) {
        this.abgleich = abgleich;
        this.zuordnungen = zuordnungen;
        this.auftraege = auftraege;
        this.jdbc = jdbc;
    }

    /** @param dokument ein Export oder eine Rechnung */
    static NeuerAuftrag zu(UUID dokument) {
        return NeuerAuftrag.fuer(NAME).mitAngaben(Map.of(DOKUMENT, dokument.toString()));
    }

    @EventListener
    void beiNeuenFakten(FaktenGelesen ereignis) {
        boolean lohntSich =
                jdbc.sql("""
                        select exists (select from buchung)
                           and exists (select from fakt where dokument_id = ? and art = 'betrag')
                        """).param(ereignis.dokument()).query(Boolean.class).single();
        if (lohntSich) {
            auftraege.stelleEin(zu(ereignis.dokument()));
        }
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Text bezeichnung() {
        return Text.von("auftrag.art.rechnungenAbgleichen");
    }

    @Override
    public Optional<LocalTime> taeglichUm() {
        return Optional.of(LocalTime.of(4, 20));
    }

    @Override
    public Abschluss fuehreAus(Auftrag auftrag) {
        String nurZu = auftrag.angaben().get(DOKUMENT);
        List<Treffer> treffer = treffer(nurZu == null ? null : UUID.fromString(nurZu));
        return () -> {
            treffer.forEach(einer -> zuordnungen.setzeVonSelbst(einer.rechnung(), einer.vorgang(), einer.offen()));
            if (nurZu == null) {
                zuordnungen.raeumeAuf();
            }
        };
    }

    private List<Treffer> treffer(@Nullable UUID dokument) {
        List<UUID> personen = jdbc.sql("select id from person where aktiv order by id")
                .query(UUID.class)
                .list();
        List<Treffer> alle = new ArrayList<>();
        for (UUID person : personen) {
            alle.addAll(Zugriff.alsPerson(person, () -> abgleich.sichere(person, dokument)));
        }
        return alle;
    }
}
