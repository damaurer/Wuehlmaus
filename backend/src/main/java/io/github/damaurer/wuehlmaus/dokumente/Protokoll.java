package io.github.damaurer.wuehlmaus.dokumente;

import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Hält fest, was sich an einem Dokument geändert hat, immer in derselben Transaktion wie die Änderung. Lesen und
 * zurücknehmen lässt es sich über {@link Verlauf}.
 */
@Component
public class Protokoll {

    private final JdbcClient jdbc;
    private final JsonMapper json;

    Protokoll(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /**
     * Eine Änderung.
     *
     * @param ich wer sie wollte, {@code null}, wenn sie von selbst geschah
     * @param art Name einer {@link Verlaufsart}, sie bestimmt auch den Typ von {@code vorher} und {@code nachher}
     * @param vorgang woran sich der Eintrag wiederfinden lässt, etwa die Id der Einordnung
     * @param vorher der Stand davor, {@code null}, wenn es keinen gab
     * @param nimmtZurueck der Eintrag, dessen Änderung damit rückgängig gemacht ist
     */
    public record Aenderung(
            @Nullable UUID ich,
            String art,
            UUID dokument,
            @Nullable UUID vorgang,
            @Nullable Object vorher,
            Object nachher,
            @Nullable UUID nimmtZurueck) {}

    /** Nur mit {@code Zugriff.alsDienst}. */
    public void schreibe(Aenderung aenderung) {
        jdbc.sql("""
                        insert into protokoll (person_id, art, dokument_id, vorgang_id, vorher, nachher, nimmt_zurueck)
                        values (cast(? as uuid), ?, ?, cast(? as uuid), ?::jsonb, ?::jsonb, cast(? as uuid))
                        """)
                .params(
                        aenderung.ich(),
                        aenderung.art(),
                        aenderung.dokument(),
                        aenderung.vorgang(),
                        aenderung.vorher() == null ? null : json.writeValueAsString(aenderung.vorher()),
                        json.writeValueAsString(aenderung.nachher()),
                        aenderung.nimmtZurueck())
                .update();
    }

    /** Der jüngste Eintrag, der genau das getan hat. Fehlt nur bei Änderungen aus der Zeit vor dem Verlauf. */
    public @Nullable UUID finde(UUID dokument, String art, @Nullable Object vorher, Object nachher) {
        return jdbc.sql("""
                        select id from protokoll
                         where dokument_id = ? and art = ? and vorher is not distinct from ?::jsonb and nachher = ?::jsonb
                         order by id desc limit 1
                        """)
                .params(
                        dokument,
                        art,
                        vorher == null ? null : json.writeValueAsString(vorher),
                        json.writeValueAsString(nachher))
                .query(UUID.class)
                .optional()
                .orElse(null);
    }

    @Nullable
    UUID zuVorgang(String art, UUID vorgang) {
        return jdbc.sql("select id from protokoll where art = ? and vorgang_id = ? order by id desc limit 1")
                .params(art, vorgang)
                .query(UUID.class)
                .optional()
                .orElse(null);
    }
}
