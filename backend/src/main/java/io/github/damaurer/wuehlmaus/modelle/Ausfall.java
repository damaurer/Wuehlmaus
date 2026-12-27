package io.github.damaurer.wuehlmaus.modelle;

import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Merkt sich, seit wann das eingestellte LLM fehlt, auch über einen Neustart hinweg. */
@Component
class Ausfall {

    private static final String SCHLUESSEL = "llm_ausfall";

    private final JdbcClient jdbc;
    private final Clock uhr;

    private boolean geladen;
    private volatile @Nullable Instant seit;

    Ausfall(JdbcClient jdbc, Clock uhr) {
        this.jdbc = jdbc;
        this.uhr = uhr;
    }

    /** Leer, wenn es da ist, keines eingestellt ist oder das noch nicht feststeht. */
    Optional<Instant> seit() {
        return Optional.ofNullable(seit);
    }

    /** Solange es nur geprüft wird, bleibt es beim bisherigen Stand. */
    synchronized void vermerke(Llm.Zustand zustand) {
        if (!geladen) {
            seit = Zugriff.alsDienst(this::lies);
            geladen = true;
        }
        if (zustand == Llm.Zustand.NICHT_BEREIT && seit == null) {
            Instant jetzt = uhr.instant();
            Zugriff.alsDienst(
                    () -> jdbc.sql("""
                            insert into einstellung (schluessel, wert) values (?, to_jsonb(?::text))
                            on conflict (schluessel) do update set wert = excluded.wert
                            """).params(SCHLUESSEL, jetzt.toString()).update());
            seit = jetzt;
        } else if ((zustand == Llm.Zustand.BEREIT || zustand == Llm.Zustand.NICHT_EINGESTELLT) && seit != null) {
            Zugriff.alsDienst(() -> jdbc.sql("delete from einstellung where schluessel = ?")
                    .param(SCHLUESSEL)
                    .update());
            seit = null;
        }
    }

    private @Nullable Instant lies() {
        return jdbc.sql("select wert #>> '{}' from einstellung where schluessel = ?")
                .param(SCHLUESSEL)
                .query(String.class)
                .optional()
                .map(Instant::parse)
                .orElse(null);
    }
}
