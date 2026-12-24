package io.github.damaurer.wuehlmaus.dokumente;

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

/** Eigene und gemeinsame Dokumente, die seit dem letzten Besuch dazukamen. */
@Component
@Order(1)
class NeueDokumente implements Neuigkeitenquelle {

    private record Zahlen(long neu, long unsicher, @Nullable OffsetDateTime zuletzt) {}

    private final JdbcClient jdbc;
    private final Einordnungen einordnungen;

    NeueDokumente(JdbcClient jdbc, Einordnungen einordnungen) {
        this.jdbc = jdbc;
        this.einordnungen = einordnungen;
    }

    @Override
    public String art() {
        return "neue_dokumente";
    }

    /** Zählt dasselbe, was {@link Dokumente#liste} mit {@code neuSeit} zeigt. */
    @Override
    public Optional<Meldung> meldung(UUID ich, Instant seit) {
        Zahlen zahlen = jdbc.sql(
                        """
                        select count(*) as neu, count(*) filter (where exists (
                                 select from zuordnung z where z.dokument_id = d.id and z.unsicher and %s)) as unsicher,
                               max(n.seit) as zuletzt
                          from dokument d join dokument_neu n on n.dokument_id = d.id
                         where n.person_id = :ich and n.seit > :seit and %s and %s and %s
                        """.formatted(Einordnungen.OFFEN, Dokumente.SICHTBAR, Dokumente.BRAUCHBAR, Dokumente.GEHOERT))
                .param("ich", ich)
                .param("besitzer", ich)
                .param("seit", seit.atOffset(ZoneOffset.UTC))
                .param("jetzt", einordnungen.jetzt())
                .query(Zahlen.class)
                .single();
        return Optional.ofNullable(zahlen.zuletzt())
                .map(zuletzt -> new Meldung(
                        Text.von("neuigkeit.dokumente", "anzahl", zahlen.neu(), "unsicher", zahlen.unsicher()),
                        "/dokumente?neuSeit=" + seit,
                        zuletzt.toInstant()));
    }
}
