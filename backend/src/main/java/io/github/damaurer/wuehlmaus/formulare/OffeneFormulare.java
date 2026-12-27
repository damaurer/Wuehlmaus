package io.github.damaurer.wuehlmaus.formulare;

import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.fakten.Fristen;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Vorausgefüllte Formulare, die noch niemand erledigt hat. */
@Component
public class OffeneFormulare {

    /** @param frist bis dahin will der Absender eine Antwort. Fehlt, wenn keine bekannt oder sie vorbei ist */
    public record OffenesFormular(
            Dokument dokument, @Nullable LocalDate frist) {}

    private record Bereites(Instant seit, boolean altbestand) {}

    private final JdbcClient jdbc;
    private final Dokumente dokumente;
    private final Fristen fristen;

    OffeneFormulare(JdbcClient jdbc, Dokumente dokumente, Fristen fristen) {
        this.jdbc = jdbc;
        this.dokumente = dokumente;
        this.fristen = fristen;
    }

    /**
     * Was am frühesten zurückmuss, zuerst, ohne Frist die neuesten zuerst. Was schon vor der Wühlmaus da war, zählt nur mit
     * einer Frist, sonst stünde dort jeder alte Vordruck.
     *
     * @param vorfilter wer sich um die eigenen kümmert, sieht dasselbe wie mit {@link Vorfilter#FUER_MICH}: alles, was die
     *     Person betrifft, siehe {@link #betreffende}
     */
    public List<OffenesFormular> liste(UUID ich, Vorfilter vorfilter) {
        return offene(ich, vorfilter, null);
    }

    /** Ob sich darin noch etwas ändern lässt, auch wenn es andere betrifft oder aus der Zeit vor der Wühlmaus ist. */
    public boolean istOffen(UUID ich, long nummer) {
        return jdbc.sql("""
                        select exists (select from formular f
                                        where f.dokument_id = ? and f.zugeordnet and not f.gesperrt and not exists (
                                          select from formular_erledigt e
                                           where e.dokument_id = f.dokument_id and e.sha256 = f.sha256))
                        """)
                .param(dokumente.finde(ich, nummer).id())
                .query(Boolean.class)
                .single();
    }

    /** Die davon, die nach diesem Zeitpunkt vorausgefüllt wurden oder die Person erst seitdem betreffen. */
    List<OffenesFormular> neue(UUID ich, Instant seit) {
        return offene(ich, Vorfilter.FUER_MICH, seit);
    }

    private List<OffenesFormular> offene(UUID ich, Vorfilter vorfilter, @Nullable Instant seit) {
        Map<UUID, Bereites> bereite = new HashMap<>();
        jdbc.sql("""
                        select f.dokument_id, d.altbestand, greatest(f.zugeordnet_am, (
                                 select max(n.seit) from dokument_neu n
                                  where n.dokument_id = f.dokument_id and n.person_id = ? and isfinite(n.seit))) as seit
                          from formular f join dokument d on d.id = f.dokument_id
                         where f.zugeordnet and not f.gesperrt and not exists (
                           select from formular_erledigt e where e.dokument_id = f.dokument_id and e.sha256 = f.sha256)
                        """).param(ich).query(satz -> {
            bereite.put(
                    satz.getObject("dokument_id", UUID.class),
                    new Bereites(
                            satz.getObject("seit", OffsetDateTime.class).toInstant(), satz.getBoolean("altbestand")));
        });
        if (seit != null) {
            bereite.values().removeIf(eines -> !eines.seit().isAfter(seit));
        }
        List<UUID> ids = List.copyOf(bereite.keySet());
        List<Dokument> passende = vorfilter.equals(Vorfilter.FUER_MICH) || vorfilter.equals(Vorfilter.von(ich))
                ? betreffende(dokumente, ich, ids)
                : dokumente.finde(ich, ids, vorfilter);
        return passende.stream()
                .map(dokument -> new OffenesFormular(
                        dokument, fristen.antwort(ich, dokument.nummer()).orElse(null)))
                .filter(formular -> formular.frist() != null
                        || !bereite.get(formular.dokument().id()).altbestand())
                .sorted(Comparator.comparing(
                                OffenesFormular::frist, Comparator.nullsLast(Comparator.<LocalDate>naturalOrder()))
                        .thenComparing(
                                formular ->
                                        bereite.get(formular.dokument().id()).seit(),
                                Comparator.reverseOrder()))
                .toList();
    }

    /** Ob sich ein Formular an die Person richtet. */
    public static boolean betrifft(Dokumente dokumente, UUID ich, UUID dokument) {
        return !betreffende(dokumente, ich, List.of(dokument)).isEmpty();
    }

    /** Ein Formular geht an die Person, der das Dokument gehört, sonst an alle, die sich darum kümmern. */
    static List<Dokument> betreffende(Dokumente dokumente, UUID ich, List<UUID> ids) {
        return ids.isEmpty()
                ? List.of()
                : Stream.concat(
                                dokumente.finde(ich, ids, Vorfilter.von(ich)).stream()
                                        .filter(dokument -> !dokument.besitzer().isEmpty()),
                                dokumente.finde(ich, ids, Vorfilter.FUER_MICH).stream()
                                        .filter(dokument -> dokument.besitzer().isEmpty()))
                        .toList();
    }
}
