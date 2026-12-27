package io.github.damaurer.wuehlmaus.einrichtung;

import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Wie weit die Einrichtung ist, als Zeile in der Tabelle {@code einstellung}. Nur in {@code Zugriff.alsDienst}.
 *
 * <p>Die Zeile entsteht mit dem ersten Konto. Bei einer Installation, die es vorher schon gab, fehlt sie, und dann
 * läuft keine Einrichtung.
 */
@Component
public class Einrichtungsstand {

    /** @param schritte was der Verwalter mit einem Schritt getan hat, nach dem Namen seiner Art */
    record Stand(boolean laeuft, Map<Einrichtungsschritt.Art, Ergebnis> schritte) {}

    enum Ergebnis {
        ERLEDIGT,
        UEBERSPRUNGEN
    }

    private static final String SCHLUESSEL = "einrichtung";

    private final JdbcClient jdbc;
    private final JsonMapper json;

    Einrichtungsstand(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** Zusammen mit dem ersten Konto. */
    public void beginne() {
        jdbc.sql("""
                        insert into einstellung (schluessel, wert) values (?, '{"laeuft": true, "schritte": {}}')
                        on conflict (schluessel) do update set wert = excluded.wert
                        """).param(SCHLUESSEL).update();
    }

    public boolean laeuft() {
        return lies().laeuft();
    }

    Stand lies() {
        Optional<String> wert = jdbc.sql("select wert from einstellung where schluessel = ?")
                .param(SCHLUESSEL)
                .query(String.class)
                .optional();
        return wert.map(text -> json.readValue(text, Stand.class)).orElseGet(() -> new Stand(false, Map.of()));
    }

    /** In einem Befehl, damit zwei Verwalter sich nichts überschreiben. */
    void merke(Einrichtungsschritt.Art art, Ergebnis ergebnis) {
        jdbc.sql("""
                        insert into einstellung (schluessel, wert)
                        values (:schluessel, jsonb_build_object(
                          'laeuft', false, 'schritte', jsonb_build_object(:art::text, :ergebnis::text)))
                        on conflict (schluessel) do update
                          set wert = jsonb_set(einstellung.wert, array['schritte', :art], to_jsonb(:ergebnis::text))
                        """)
                .param("schluessel", SCHLUESSEL)
                .param("art", art.name())
                .param("ergebnis", ergebnis.name())
                .update();
    }

    void schliesseAb() {
        jdbc.sql("update einstellung set wert = jsonb_set(wert, '{laeuft}', 'false') where schluessel = ?")
                .param(SCHLUESSEL)
                .update();
    }
}
