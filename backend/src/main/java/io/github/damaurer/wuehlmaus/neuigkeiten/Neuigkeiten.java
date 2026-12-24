package io.github.damaurer.wuehlmaus.neuigkeiten;

import io.github.damaurer.wuehlmaus.api.Text;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Fasst alle {@link Neuigkeitenquelle Quellen} zusammen und merkt sich je Person, was sie schon kennt. */
@Component
public class Neuigkeiten {

    /** Wie {@link Neuigkeitenquelle.Meldung}, dazu die Art. */
    public record Neuigkeit(String art, Text text, String adresse, Instant bis) {}

    /** Eine Neuigkeit, die die Person angesehen oder geschlossen hat. */
    public record Gesehen(String art, Instant bis) {}

    private final JdbcClient jdbc;
    private final List<Neuigkeitenquelle> quellen;
    private final Clock uhr;

    Neuigkeiten(JdbcClient jdbc, List<Neuigkeitenquelle> quellen, Clock uhr) {
        this.jdbc = jdbc;
        this.quellen = quellen;
        this.uhr = uhr;
    }

    public List<Neuigkeit> liste(UUID ich) {
        return quellen.stream()
                .flatMap(quelle -> quelle.meldung(ich, kenntBis(ich, quelle.art())).stream()
                        .map(meldung -> new Neuigkeit(quelle.art(), meldung.text(), meldung.adresse(), meldung.bis())))
                .toList();
    }

    /** Dieselben erscheinen danach nicht mehr. Was inzwischen dazukam, erscheint noch. */
    public void merke(UUID ich, List<Gesehen> gesehen) {
        Instant jetzt = uhr.instant();
        for (Gesehen eine : gesehen) {
            if (quellen.stream().noneMatch(quelle -> quelle.art().equals(eine.art()))) {
                continue;
            }
            // Ein Zeitpunkt in der Zukunft verschwiege, was erst noch kommt, und ein zweites Gerät mit älterem
            // Stand brächte Bekanntes zurück.
            Instant bis = eine.bis().isAfter(jetzt) ? jetzt : eine.bis();
            jdbc.sql("""
                            insert into neuigkeit_gesehen (person_id, art, bis) values (?, ?, ?)
                            on conflict (person_id, art) do update set bis = greatest(neuigkeit_gesehen.bis, excluded.bis)
                            """).params(ich, eine.art(), bis.atOffset(ZoneOffset.UTC)).update();
        }
    }

    private Instant kenntBis(UUID ich, String art) {
        return jdbc.sql("""
                        select coalesce((select bis from neuigkeit_gesehen where person_id = p.id and art = :art),
                                        p.angelegt_am)
                          from person p where p.id = :ich
                        """)
                .param("ich", ich)
                .param("art", art)
                .query(OffsetDateTime.class)
                .single()
                .toInstant();
    }
}
