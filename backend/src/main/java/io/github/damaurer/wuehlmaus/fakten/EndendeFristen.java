package io.github.damaurer.wuehlmaus.fakten;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.fakten.Fristen.Frist;
import io.github.damaurer.wuehlmaus.neuigkeiten.Neuigkeitenquelle;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Fristen, die bald enden, aus Dokumenten, um die sich die Person kümmert. An jede erinnert die App einmal. */
@Component
@Order(1)
class EndendeFristen implements Neuigkeitenquelle {

    static final int TAGE_VORHER = 7;

    private final Fristen fristen;
    private final JdbcClient jdbc;
    private final Clock uhr;

    EndendeFristen(Fristen fristen, JdbcClient jdbc, Clock uhr) {
        this.fristen = fristen;
        this.jdbc = jdbc;
        this.uhr = uhr;
    }

    @Override
    public String art() {
        return "frist";
    }

    /** Neu ist auch, was erst seitdem gelesen wurde oder worum sich die Person erst seitdem kümmert. */
    @Override
    public Optional<Meldung> meldung(UUID ich, Instant seit) {
        Instant jetzt = uhr.instant();
        List<Frist> bald = fristen.bald(ich, Vorfilter.FUER_MICH, TAGE_VORHER);
        LocalDate schonGemeldetBis = LocalDate.ofInstant(seit, uhr.getZone()).plusDays(TAGE_VORHER);
        List<UUID> frueher = bald.stream()
                .filter(frist -> !frist.tag().isAfter(schonGemeldetBis))
                .map(frist -> frist.angabe().id())
                .toList();
        long seitdemDazu = frueher.isEmpty()
                ? 0
                : jdbc.sql("""
                        select count(*) from fakt f
                         where f.id = any (:ids) and (uuid_extract_timestamp(f.id) > :seit or exists (
                           select from dokument_neu n
                            where n.dokument_id = f.dokument_id and n.person_id = :ich and n.seit > :seit))
                        """)
                        .param("ids", frueher.toArray(UUID[]::new))
                        .param("ich", ich)
                        .param("seit", seit.atOffset(ZoneOffset.UTC))
                        .query(Long.class)
                        .single();
        long anzahl = bald.size() - frueher.size() + seitdemDazu;
        return anzahl == 0
                ? Optional.empty()
                : Optional.of(new Meldung(
                        Text.von("neuigkeit.frist", "anzahl", anzahl, "tage", TAGE_VORHER),
                        "/ueberblick?wer=verantwortlich",
                        jetzt));
    }
}
