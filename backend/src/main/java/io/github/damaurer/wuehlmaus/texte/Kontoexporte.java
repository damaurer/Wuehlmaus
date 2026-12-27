package io.github.damaurer.wuehlmaus.texte;

import io.github.damaurer.wuehlmaus.texte.Kontoexport.Art;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** Die Tabelle {@code kontoexport}. Es gelten die Rechte des Aufrufers. */
@Component
public class Kontoexporte {

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final ApplicationEventPublisher ereignisse;

    Kontoexporte(JdbcClient jdbc, JsonMapper json, ApplicationEventPublisher ereignisse) {
        this.jdbc = jdbc;
        this.json = json;
        this.ereignisse = ereignisse;
    }

    /** Leer, wenn das Dokument keiner ist oder jemand gesagt hat, dass es keiner ist. */
    public Optional<Kontoexport> zu(UUID dokument) {
        return jdbc.sql("select art, konto, zeilen from kontoexport where dokument_id = ? and not verworfen")
                .param(dokument)
                .query((satz, nr) -> new Kontoexport(
                        Art.valueOf(satz.getString("art").toUpperCase(Locale.ROOT)),
                        satz.getString("konto"),
                        Arrays.stream(json.readValue(satz.getString("zeilen"), String[][].class))
                                .map(List::of)
                                .toList()))
                .optional();
    }

    public boolean istEiner(UUID dokument) {
        return jdbc.sql("select exists (select from kontoexport where dokument_id = ? and not verworfen)")
                .param(dokument)
                .query(Boolean.class)
                .single();
    }

    /**
     * Manche Tabelle sieht nur so aus. Danach gilt das Dokument als neu gelesen, damit die übrigen Teile der App
     * nachholen, was sie bei einem Export nicht tun. Läuft mit {@code Zugriff.alsDienst}.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void verwirf(UUID dokument, boolean verworfen) {
        jdbc.sql("update kontoexport set verworfen = ? where dokument_id = ?")
                .params(verworfen, dokument)
                .update();
        ereignisse.publishEvent(new TextGelesen(dokument));
    }

    /** Was jemand dazu gesagt hat, bleibt. */
    void speichere(UUID dokument, Kontoexport export) {
        jdbc.sql("""
                        insert into kontoexport (dokument_id, art, konto, kopf, zeilen)
                        values (?, ?, ?, ?, ?::jsonb)
                        on conflict (dokument_id) do update
                          set art = excluded.art, konto = excluded.konto, kopf = excluded.kopf, zeilen = excluded.zeilen
                        """)
                .params(
                        dokument,
                        export.art().name().toLowerCase(Locale.ROOT),
                        export.konto(),
                        export.kopf(),
                        json.writeValueAsString(export.zeilen()))
                .update();
    }

    void entferne(UUID dokument) {
        jdbc.sql("delete from kontoexport where dokument_id = ?")
                .param(dokument)
                .update();
    }
}
