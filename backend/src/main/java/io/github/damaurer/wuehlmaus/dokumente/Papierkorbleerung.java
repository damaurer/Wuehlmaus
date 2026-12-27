package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart;
import java.time.LocalTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Stellt jeden Tag fest, wessen Zeit im {@link Papierkorb} um ist. */
@Component
class Papierkorbleerung implements Auftragsart {

    static final String NAME = "geloeschtes_entfernen";

    private final JdbcClient jdbc;
    private final Auftraege auftraege;

    Papierkorbleerung(JdbcClient jdbc, Auftraege auftraege) {
        this.jdbc = jdbc;
        this.auftraege = auftraege;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Text bezeichnung() {
        return Text.von("auftrag.art.geloeschtesEntfernen");
    }

    @Override
    public Optional<LocalTime> taeglichUm() {
        return Optional.of(LocalTime.of(3, 40));
    }

    /** Auch noch einmal, was beim vorigen Mal gescheitert ist, etwa weil die Ablage nicht erreichbar war. */
    @Override
    public Abschluss fuehreAus(Auftrag auftrag) {
        return () -> jdbc.sql("""
                        select d.id from dokument d
                         where d.geloescht_am is not null and not noch_im_papierkorb(d.geloescht_am, d.endgueltig)
                           and not exists (
                             select from auftrag a where a.art = ? and a.zustand in ('bereit', 'laeuft')
                                and a.angaben ->> ? = d.id::text)
                         order by d.id
                        """)
                .params(Dokumententfernung.NAME, Dokumententfernung.DOKUMENT)
                .query(UUID.class)
                .list()
                .forEach(dokument -> auftraege.stelleEin(Dokumententfernung.auftrag(dokument)));
    }
}
