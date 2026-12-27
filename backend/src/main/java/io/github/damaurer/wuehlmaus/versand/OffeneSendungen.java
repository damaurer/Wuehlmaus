package io.github.damaurer.wuehlmaus.versand;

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

/** Sagt beim Öffnen der App, dass eine bestätigte E-Mail nicht oder vielleicht nicht hinausging. */
@Component
@Order(1)
class OffeneSendungen implements Neuigkeitenquelle {

    private record Stand(long anzahl, @Nullable OffsetDateTime zuletzt) {}

    private final JdbcClient jdbc;

    OffeneSendungen(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String art() {
        return "versand";
    }

    @Override
    public Optional<Meldung> meldung(UUID ich, Instant seit) {
        Stand stand = jdbc.sql("""
                        select count(distinct k.id) as anzahl, max(s.beendet_am) as zuletzt
                          from sendung s join versandkarte k on k.id = s.karte_id
                         where s.person_id = ? and s.beendet_am > ? and (s.zustand = 'unklar' or s.zustand = 'gescheitert'
                           and s.beendet_am >= k.geaendert_am
                           and not exists (select from sendung n where n.karte_id = k.id and n.zustand <> 'gescheitert'))
                        """)
                .params(ich, seit.atOffset(ZoneOffset.UTC))
                .query(Stand.class)
                .single();
        return stand.zuletzt() == null
                ? Optional.empty()
                : Optional.of(new Meldung(
                        Text.von("neuigkeit.versand", "anzahl", stand.anzahl()),
                        "/versand",
                        stand.zuletzt().toInstant()));
    }
}
