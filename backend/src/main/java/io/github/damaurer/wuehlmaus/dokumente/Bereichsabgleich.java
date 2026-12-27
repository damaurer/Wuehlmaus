package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart;
import java.time.LocalTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Sieht jeden Tag nach, ob Beschränktes noch im offenen Archiv liegt oder Offenes im beschränkten Bereich, und bringt es
 * hinüber. Übrig bleibt so etwas nur, wenn der Umzug gescheitert ist, etwa weil die Ablage lange nicht erreichbar war.
 */
@Component
class Bereichsabgleich implements Auftragsart {

    static final String NAME = "bereiche_abgleichen";

    private final JdbcClient jdbc;
    private final Archivierung archivierung;

    Bereichsabgleich(JdbcClient jdbc, Archivierung archivierung) {
        this.jdbc = jdbc;
        this.archivierung = archivierung;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Text bezeichnung() {
        return Text.von("auftrag.art.bereicheAbgleichen");
    }

    @Override
    public Optional<LocalTime> taeglichUm() {
        return Optional.of(LocalTime.of(3, 50));
    }

    @Override
    public Abschluss fuehreAus(Auftrag auftrag) {
        return () -> jdbc.sql("""
                        select distinct d.id from dokument d join datei f on f.dokument_id = d.id
                         where f.vermisst_seit is null and
                        """ + Archivierung.IM_FALSCHEN_BEREICH + " order by d.id")
                .query(UUID.class)
                .list()
                .forEach(archivierung::veranlasse);
    }
}
