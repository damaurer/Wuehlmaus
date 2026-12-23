package io.github.damaurer.wuehlmaus.modelle;

import io.github.damaurer.wuehlmaus.zugaenge.Ziel;
import io.github.damaurer.wuehlmaus.zugaenge.Zielquelle;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Die Zeile des LLM in der Tabelle {@code einstellung}. Nur in {@code Zugriff.alsDienst}. */
@Component
class Speicher implements Zielquelle {

    private static final String SCHLUESSEL = "llm";

    private final JdbcClient jdbc;
    private final JsonMapper json;

    Speicher(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    Optional<Einstellung> lies() {
        return jdbc.sql("select wert from einstellung where schluessel = ?")
                .param(SCHLUESSEL)
                .query(String.class)
                .optional()
                .map(wert -> json.readValue(wert, Einstellung.class));
    }

    @Override
    public List<Ziel> ziele() {
        return lies().stream()
                .map(llm -> Ziel.fuer(
                        llm.adresse(),
                        "LLM",
                        "Deine Fragen und Textstellen aus Dokumenten, auch Sensibles wie eine Steuernummer.",
                        llm.ausserhalbBestaetigt()))
                .toList();
    }

    void schreibe(Einstellung einstellung) {
        jdbc.sql("""
                        insert into einstellung (schluessel, wert) values (?, ?::jsonb)
                        on conflict (schluessel) do update set wert = excluded.wert
                        """).params(SCHLUESSEL, json.writeValueAsString(einstellung)).update();
    }

    void loesche() {
        jdbc.sql("delete from einstellung where schluessel = ?")
                .param(SCHLUESSEL)
                .update();
    }

    /** Bis zum Ende der Transaktion ändert niemand sonst die Einstellung, auch wenn es noch keine gibt. */
    void sperre() {
        jdbc.sql("lock table einstellung in share row exclusive mode").update();
    }
}
