package io.github.damaurer.wuehlmaus.kontobewegungen;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** Die Tabelle {@code csvzuordnung}: einmal je Bank bestätigt, danach gilt es für jeden Export mit diesen Spalten. */
@Component
class Spaltenwahlen {

    private final JdbcClient jdbc;
    private final JsonMapper json;

    Spaltenwahlen(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    Optional<Spaltenwahl> zu(String kopf) {
        return jdbc.sql("select spalten from csvzuordnung where kopf = ?")
                .param(kopf)
                .query(String.class)
                .optional()
                .map(spalten -> json.readValue(spalten, Spaltenwahl.class));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    void speichere(UUID ich, String kopf, Spaltenwahl wahl) {
        jdbc.sql("""
                        insert into csvzuordnung (kopf, spalten, person_id) values (?, ?::jsonb, ?)
                        on conflict (kopf) do update
                          set spalten = excluded.spalten, person_id = excluded.person_id, geaendert_am = now()
                        """).params(kopf, json.writeValueAsString(wahl), ich).update();
    }

    /** Alle Exporte derselben Bank. Läuft mit {@code Zugriff.alsDienst}. */
    List<UUID> dokumente(String kopf) {
        return jdbc.sql("select dokument_id from kontoexport where kopf = ? and not verworfen order by dokument_id")
                .param(kopf)
                .query(UUID.class)
                .list();
    }
}
