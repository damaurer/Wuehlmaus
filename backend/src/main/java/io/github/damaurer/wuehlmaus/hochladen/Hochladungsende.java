package io.github.damaurer.wuehlmaus.hochladen;

import io.github.damaurer.wuehlmaus.ablage.AblageNichtErreichbar;
import io.github.damaurer.wuehlmaus.ablage.Zwischenlager;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Vergisst, was niemand mehr fortsetzt, und leert das Zwischenlager davon. */
@Component
class Hochladungsende implements Auftragsart {

    static final String NAME = "hochladungen_aufraeumen";

    /** So lange lässt sich nachsehen, was aus einer Datei wurde. Eine, mit der es nicht weitergeht, wartet auch so lange. */
    private static final int TAGE = 7;

    private final JdbcClient jdbc;
    private final Zwischenlager lager;
    private final Duration aufheben;

    Hochladungsende(JdbcClient jdbc, Zwischenlager lager, @Value("${wuehlmaus.hochladen.aufheben}") Duration aufheben) {
        this.jdbc = jdbc;
        this.lager = lager;
        this.aufheben = aufheben;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Text bezeichnung() {
        return Text.von("auftrag.art.hochladungenAufraeumen");
    }

    @Override
    public Optional<LocalTime> taeglichUm() {
        return Optional.of(LocalTime.of(4, 10));
    }

    @Override
    public Abschluss fuehreAus(Auftrag auftrag) throws IOException {
        jdbc.sql("""
                        delete from hochladung
                         where geaendert_am < now() - case zustand when 'offen' then ? else ? end * interval '1 second'
                        """)
                .params(aufheben.toSeconds(), Duration.ofDays(TAGE).toSeconds())
                .update();
        Set<String> gebraucht = new HashSet<>(jdbc.sql("select id::text from hochladung where zustand <> 'fertig'")
                .query(String.class)
                .list());
        try {
            lager.raeumeAuf(Instant.now().minus(Duration.ofDays(1)), gebraucht);
        } catch (AblageNichtErreichbar e) {
            // Darauf weist die App schon hin, und morgen ist der nächste Versuch.
        }
        return Abschluss.NICHTS;
    }
}
