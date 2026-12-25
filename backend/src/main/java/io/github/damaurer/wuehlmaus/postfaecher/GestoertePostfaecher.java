package io.github.damaurer.wuehlmaus.postfaecher;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.neuigkeiten.Neuigkeitenquelle;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Sagt beim Öffnen der App, dass aus einem eigenen Postfach nichts mehr ankommt. Was hilft, steht unter „Quellen“. */
@Component
@Order(3)
class GestoertePostfaecher implements Neuigkeitenquelle {

    private record Stand(long anzahl, @Nullable OffsetDateTime zuletzt) {}

    private final JdbcClient jdbc;

    GestoertePostfaecher(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String art() {
        return "postfaecher";
    }

    @Override
    public Optional<Meldung> meldung(UUID ich, Instant seit) {
        Stand stand = jdbc.sql("select anzahl, zuletzt from gestoerte_postfaecher(?)")
                .param(seit.atOffset(ZoneOffset.UTC))
                .query(Stand.class)
                .single();
        return stand.anzahl() == 0
                ? Optional.empty()
                : Optional.of(new Meldung(
                        Text.von("neuigkeit.postfaecher", "anzahl", stand.anzahl()),
                        "/quellen",
                        stand.zuletzt().toInstant()));
    }
}
