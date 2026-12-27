package io.github.damaurer.wuehlmaus.websuche;

import io.github.damaurer.wuehlmaus.websuche.Websucheinstellung.Anbieter;
import io.github.damaurer.wuehlmaus.websuche.Websucheinstellungen.Verlaesslichkeit;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Zählt, wie Suchen ausgingen, ohne Suchtext und ohne Person. Nur in {@code Zugriff.alsDienst}. */
@Component
class Websuchergebnisse {

    static final String TREFFER = "treffer";
    static final String NICHTS = "nichts";
    static final String GESCHEITERT = "gescheitert";

    private static final Duration GEZAEHLT = Duration.ofDays(30);

    private final JdbcClient jdbc;
    private final Clock uhr;

    Websuchergebnisse(JdbcClient jdbc, Clock uhr) {
        this.jdbc = jdbc;
        this.uhr = uhr;
    }

    /** Vergisst dabei, was nicht mehr zählt. */
    void merke(Anbieter anbieter, String ergebnis) {
        jdbc.sql("delete from websuche_ergebnis where am < ?").param(ab()).update();
        jdbc.sql("insert into websuche_ergebnis (anbieter, ergebnis, am) values (?, ?, ?)")
                .params(anbieter.gespeichert(), ergebnis, OffsetDateTime.now(uhr))
                .update();
    }

    Verlaesslichkeit verlaesslichkeit() {
        return jdbc.sql("""
                        select count(*) as suchen,
                               count(*) filter (where ergebnis = 'treffer') as mit_treffern,
                               count(*) filter (where ergebnis = 'nichts') as ohne_treffer,
                               count(*) filter (where ergebnis = 'gescheitert') as gescheitert
                          from websuche_ergebnis where am >= ?
                        """).param(ab()).query(Verlaesslichkeit.class).single();
    }

    private OffsetDateTime ab() {
        return OffsetDateTime.now(uhr).minus(GEZAEHLT);
    }
}
