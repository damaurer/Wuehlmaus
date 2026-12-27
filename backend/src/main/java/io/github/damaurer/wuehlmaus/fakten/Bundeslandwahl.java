package io.github.damaurer.wuehlmaus.fakten;

import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import java.util.Locale;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Das Bundesland des Haushalts. Fragen muss die App danach nur einmal, ändern darf es jeder. */
@Component
class Bundeslandwahl {

    /** Steht auch in V52__einspruchsfrist.sql. */
    private static final String SCHLUESSEL = "bundesland";

    private final JdbcClient jdbc;

    Bundeslandwahl(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Bundesland> gewaehlt() {
        return jdbc.sql("select bundesland()")
                .query(String.class)
                .optional()
                .map(land -> Bundesland.valueOf(land.toUpperCase(Locale.ROOT)));
    }

    void waehle(Bundesland land) {
        Zugriff.alsDienst(() -> jdbc.sql("""
                        insert into einstellung (schluessel, wert) values (?, to_jsonb(?::text))
                        on conflict (schluessel) do update set wert = excluded.wert
                        """)
                .params(SCHLUESSEL, land.name().toLowerCase(Locale.ROOT))
                .update());
    }
}
