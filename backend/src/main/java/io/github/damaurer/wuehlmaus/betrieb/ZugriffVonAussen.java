package io.github.damaurer.wuehlmaus.betrieb;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.neuigkeiten.Neuigkeitenquelle;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Sagt dem Verwalter beim Öffnen der App, dass sie von außerhalb des Heimnetzes erreichbar sein könnte. */
@Component
@Order(0)
class ZugriffVonAussen implements Neuigkeitenquelle {

    private final Zugriffssperre sperre;
    private final JdbcClient jdbc;

    ZugriffVonAussen(Zugriffssperre sperre, JdbcClient jdbc) {
        this.sperre = sperre;
        this.jdbc = jdbc;
    }

    @Override
    public String art() {
        return "zugriff";
    }

    @Override
    public Optional<Meldung> meldung(UUID ich, Instant seit) {
        return sperre.vonAussen()
                .filter(fremd -> fremd.zuletzt().isAfter(seit))
                .filter(fremd -> jdbc.sql("select exists (select from person where id = ? and rolle = 'verwalter')")
                        .param(ich)
                        .query(Boolean.class)
                        .single())
                .map(fremd -> new Meldung(Text.von("neuigkeit.zugriff"), "/einstellungen", fremd.zuletzt()));
    }
}
