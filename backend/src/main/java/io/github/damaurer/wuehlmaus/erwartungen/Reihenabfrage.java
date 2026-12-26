package io.github.damaurer.wuehlmaus.erwartungen;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.mapping;
import static java.util.stream.Collectors.toMap;
import static java.util.stream.Collectors.toSet;

import io.github.damaurer.wuehlmaus.erwartungen.Reihendokument.Nummernart;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Holt nur, woran sich Reihen erkennen lassen, denn dafür zählt der ganze Bestand. Den Zeilenschutz der Datenbank
 * ergänzt {@link Erwartungen}: Es zeigt nur, was die Person sehen darf.
 */
@Component
class Reihenabfrage {

    private record Nummer(UUID dokument, Nummernart art, String wert) {}

    private final JdbcClient jdbc;

    Reihenabfrage(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Alle mit Absender, Art und Datum, noch ohne Nummern. Bei E-Rechnungen steht das alles schon fest, bevor das LLM sie
     * eingeordnet hat. Kontoexporte sind keine Auszüge, die jemand erwartet, außer jemand hat es gesagt.
     *
     * @param bis spätere Tage sind falsch gelesen
     */
    List<Reihendokument> dokumente(LocalDate bis) {
        return jdbc.sql("""
                        select * from (
                          select d.id, d.gemeinsam, w.wunsch, w.rhythmus, w.entfallen, w.geaendert_am,
                                 coalesce(a.name, r.aussteller) as absender,
                                 coalesce(t.name, case when r.dokument_id is not null then 'Rechnung' end) as art,
                                 coalesce(d.datum, r.tag) as tag,
                                 greatest(d.erstellt_am, z.am) as bekannt_seit,
                                 b.personen
                            from dokument d
                            left join absender a on a.id = d.absender_id
                            left join dokumenttyp t on t.id = d.dokumenttyp_id
                            left join erwartung w on w.dokument_id = d.id
                            left join (select dokument_id, min(erstellt_am) as am from zuordnung group by 1) z
                              on z.dokument_id = d.id
                            left join (select dokument_id, string_agg(person_id::text, ' ' order by person_id) as personen
                                         from dokument_besitzer group by 1) b on b.dokument_id = d.id
                            left join (
                              select e.dokument_id,
                                     min(angabe ->> 'wert') filter (where angabe ->> 'feld' = 'AUSSTELLER') as aussteller,
                                     min(angabe ->> 'vergleichswert')
                                       filter (where angabe ->> 'feld' = 'RECHNUNGSDATUM')::date as tag
                                from erechnung e cross join jsonb_array_elements(e.angaben) angabe
                               where not e.gutschrift group by 1) r on r.dokument_id = d.id
                           where not exists (
                             select from kontoexport k where k.dokument_id = d.id and not k.verworfen and w.dokument_id is null)) alle
                         where absender is not null and art is not null and tag <= ?
                         order by tag, id
                        """)
                .param(bis)
                .query((satz, nr) -> new Reihendokument(
                        satz.getObject("id", UUID.class),
                        satz.getString("absender"),
                        satz.getString("art"),
                        satz.getObject("tag", LocalDate.class),
                        satz.getObject("bekannt_seit", OffsetDateTime.class).toInstant(),
                        satz.getBoolean("gemeinsam")
                                ? "gemeinsam"
                                : Objects.requireNonNullElse(satz.getString("personen"), ""),
                        Map.of(),
                        Entscheidungen.lies(satz)))
                .list();
    }

    /** Nennt ein Dokument mehrere Nummern einer Art, ist nicht klar, um welche es geht, und sie fehlt. */
    Map<UUID, Map<Nummernart, String>> nummern(Collection<UUID> dokumente) {
        List<Nummer> alle = jdbc.sql("""
                        select dokument_id as dokument,
                               case when art = 'iban' then 'IBAN'
                                    when vergleichswert like 'NUMMER %' then 'VERTRAG' else 'KUNDE' end as art,
                               vergleichswert as wert
                          from fakt_geltung
                         where dokument_id = any (?)
                           and (art = 'iban' and fremd is false
                                or art = 'vertrag' and (vergleichswert like 'NUMMER %' or vergleichswert like 'KUNDE %'))
                        """)
                .param(dokumente.toArray(UUID[]::new))
                .query(Nummer.class)
                .list();
        Map<UUID, Map<Nummernart, Set<String>>> jeDokument = alle.stream()
                .collect(groupingBy(Nummer::dokument, groupingBy(Nummer::art, mapping(Nummer::wert, toSet()))));
        return jeDokument.entrySet().stream().collect(toMap(Map.Entry::getKey, eintrag -> {
            Map<Nummernart, String> eindeutige = new EnumMap<>(Nummernart.class);
            eintrag.getValue().forEach((art, werte) -> {
                if (werte.size() == 1) {
                    eindeutige.put(art, werte.iterator().next());
                }
            });
            return eindeutige;
        }));
    }
}
