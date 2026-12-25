package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.neuigkeiten.Neuigkeitenquelle;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Offene Vorschläge zu eigenen und gemeinsamen Dokumenten, die bald von selbst als angenommen gelten. Nicht dabei sind
 * die aus älteren E-Mails, sonst stünde hier wochenlang jeden Tag etwas.
 */
@Component
@Order(2)
class EndendeVorschlaege implements Neuigkeitenquelle {

    /** So lange vor dem Ende der Frist, jeder Vorschlag nur einmal. */
    static final Duration VORHER = Duration.ofDays(2);

    private final JdbcClient jdbc;
    private final Einordnungen einordnungen;

    EndendeVorschlaege(JdbcClient jdbc, Einordnungen einordnungen) {
        this.jdbc = jdbc;
        this.einordnungen = einordnungen;
    }

    @Override
    public String art() {
        return "vorschlagsfrist";
    }

    @Override
    public Optional<Meldung> meldung(UUID ich, Instant seit) {
        OffsetDateTime jetzt = einordnungen.jetzt();
        long anzahl = jdbc.sql("select count(*)" + Vorschlaege.WELCHE + """
                         and z.frist_bis > :ab and z.frist_bis <= :bis
                         and not exists (select from dokument_neu n where n.dokument_id = d.id and n.person_id = :ich
                                                                      and n.seit = '-infinity')
                        """)
                .param("ich", ich)
                .param("besitzer", ich)
                .param("jetzt", jetzt)
                .param("ab", seit.plus(VORHER).atOffset(ZoneOffset.UTC))
                .param("bis", jetzt.plus(VORHER))
                .query(Long.class)
                .single();
        return anzahl == 0
                ? Optional.empty()
                : Optional.of(new Meldung(
                        Text.von("neuigkeit.vorschlagsfrist", "anzahl", anzahl, "tage", VORHER.toDays()),
                        "/eingang",
                        jetzt.toInstant()));
    }
}
