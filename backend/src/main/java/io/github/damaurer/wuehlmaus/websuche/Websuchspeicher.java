package io.github.damaurer.wuehlmaus.websuche;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.websuche.Websucheinstellung.Anbieter;
import io.github.damaurer.wuehlmaus.zugaenge.Ziel;
import io.github.damaurer.wuehlmaus.zugaenge.Zielquelle;
import java.net.URI;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Die Zeile der Websuche in der Tabelle {@code einstellung}. Nur in {@code Zugriff.alsDienst}. */
@Component
class Websuchspeicher implements Zielquelle {

    private static final String SCHLUESSEL = "websuche";

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final URI brave;

    Websuchspeicher(JdbcClient jdbc, JsonMapper json, @Value("${wuehlmaus.websuche.brave}") URI brave) {
        this.jdbc = jdbc;
        this.json = json;
        this.brave = brave;
    }

    Optional<Websucheinstellung> lies() {
        return jdbc.sql("select wert from einstellung where schluessel = ?")
                .param(SCHLUESSEL)
                .query(String.class)
                .optional()
                .map(wert -> json.readValue(wert, Websucheinstellung.class));
    }

    /** Wohin eine Suche geht, ohne den Suchtext. */
    URI adresse(Websucheinstellung einstellung) {
        return einstellung.anbieter() == Anbieter.BRAVE || einstellung.adresse() == null
                ? brave
                : einstellung.adresse();
    }

    @Override
    public List<Ziel> ziele() {
        return lies().stream()
                .map(einstellung -> Ziel.fuer(
                        adresse(einstellung),
                        Text.von("ziel.websuche"),
                        Text.von("ziel.websucheInhalt"),
                        einstellung.ausserhalbBestaetigt()))
                .toList();
    }

    void schreibe(Websucheinstellung einstellung) {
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
