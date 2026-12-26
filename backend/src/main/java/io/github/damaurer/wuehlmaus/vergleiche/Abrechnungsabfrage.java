package io.github.damaurer.wuehlmaus.vergleiche;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.toList;

import io.github.damaurer.wuehlmaus.dokumente.Absendernamen;
import io.github.damaurer.wuehlmaus.vergleiche.Vorgaengersuche.Abrechnung;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Holt, was eine Abrechnung oder ein Bescheid sein könnte. Den Zeilenschutz der Datenbank ergänzt {@link Vergleiche}: Es
 * zeigt nur, was die Person sehen darf.
 */
@Component
class Abrechnungsabfrage {

    /** @param vomBild den Text hat die Texterkennung abgelesen */
    record Textseite(UUID dokumentId, int nr, String text, boolean vomBild) {}

    /** So viele Zeichen vom Anfang genügen, um den Zeitraum zu finden. */
    private static final int ZEICHEN = 3000;

    /**
     * Bei E-Rechnungen steht der Absender schon fest, bevor das LLM sie eingeordnet hat. Kontoexporte und Gutschriften sind
     * keine Abrechnungen, und was in den übrigen Arten steht, vergleicht niemand mit dem Vorjahr.
     */
    private static final String ABFRAGE = """
            select * from (
              select d.id, d.nummer, d.titel, coalesce(a.name, r.aussteller) as absender,
                     coalesce(d.datum, r.tag) as tag,
                     coalesce(d.datum, r.tag, d.erstellt_am::date) as etwa,
                     case when d.gemeinsam then 'gemeinsam' else coalesce(b.personen, '') end as besitz,
                     (select left(string_agg(left(s.text, %d), E'\\n' order by s.nr), %d)
                        from seite s where s.dokument_id = d.id and s.nr <= 2) as text
                from dokument d
                left join absender a on a.id = d.absender_id
                left join dokumenttyp t on t.id = d.dokumenttyp_id
                left join (select dokument_id, string_agg(person_id::text, ' ' order by person_id) as personen
                             from dokument_besitzer group by 1) b on b.dokument_id = d.id
                left join (
                  select e.dokument_id, e.gutschrift,
                         min(angabe ->> 'wert') filter (where angabe ->> 'feld' = 'AUSSTELLER') as aussteller,
                         min(angabe ->> 'vergleichswert')
                           filter (where angabe ->> 'feld' = 'RECHNUNGSDATUM')::date as tag
                    from erechnung e cross join jsonb_array_elements(e.angaben) angabe
                   group by 1, 2) r on r.dokument_id = d.id
               where not coalesce(r.gutschrift, false)
                 and (t.name is null or t.name not in ('Vertrag', 'Kontoauszug', 'Lohnabrechnung', 'Mahnung',
                                                       'Quittung', 'Bescheinigung'))
                 and not exists (select from kontoexport x where x.dokument_id = d.id and not x.verworfen)) alle
             where absender is not null
            """.formatted(ZEICHEN, ZEICHEN);

    private final JdbcClient jdbc;

    Abrechnungsabfrage(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Alle, deren Zeitraum feststeht. */
    List<Abrechnung> seit(LocalDate tag) {
        return lies(jdbc.sql(ABFRAGE + " and etwa >= ? order by nummer").param(tag));
    }

    /** Alle desselben Absenders, auch das Dokument selbst. */
    List<Abrechnung> vomSelbenAbsender(UUID dokument) {
        return lies(jdbc.sql("with alle as (" + ABFRAGE + ") select * from alle where "
                        + Absendernamen.vergleichbar("absender") + " = (select "
                        + Absendernamen.vergleichbar("absender") + " from alle where id = ?) order by nummer")
                .param(dokument));
    }

    /** Ob seitdem ein Dokument dazugekommen ist oder eines eingeordnet wurde. */
    boolean gibtNeueSeit(Instant seit) {
        OffsetDateTime zeit = seit.atOffset(ZoneOffset.UTC);
        return jdbc.sql("select exists (select from dokument where erstellt_am > ?)"
                        + " or exists (select from zuordnung where erstellt_am > ?)")
                .params(zeit, zeit)
                .query(Boolean.class)
                .single();
    }

    /** Der ganze Text, je Dokument die erste Seite zuerst. */
    Map<UUID, List<Textseite>> seiten(Collection<UUID> dokumente) {
        return jdbc.sql("""
                        select dokument_id, nr, text, gewinnung in ('texterkennung', 'textebene_scan') as vom_bild
                          from seite where dokument_id = any (?) order by dokument_id, nr
                        """).param(dokumente.toArray(UUID[]::new)).query(Textseite.class).list().stream()
                .collect(groupingBy(Textseite::dokumentId, toList()));
    }

    /** Ab wann die App ein Dokument kannte und eingeordnet hatte. */
    Instant bekanntSeit(UUID dokument) {
        return jdbc.sql("""
                        select greatest(erstellt_am, (select min(z.erstellt_am) from zuordnung z where z.dokument_id = d.id))
                          from dokument d where id = ?
                        """)
                .param(dokument)
                .query(OffsetDateTime.class)
                .single()
                .toInstant();
    }

    private static List<Abrechnung> lies(JdbcClient.StatementSpec abfrage) {
        return abfrage.query((satz, zeile) -> lies(satz)).list().stream()
                .flatMap(Optional::stream)
                .toList();
    }

    private static Optional<Abrechnung> lies(ResultSet satz) throws SQLException {
        String text = satz.getString("text");
        String titel = satz.getString("titel");
        Optional<Abrechnungskopf> kopf = Abrechnungskopf.lies(text == null ? "" : text, titel);
        return kopf.isEmpty()
                ? Optional.empty()
                : Optional.of(new Abrechnung(
                        satz.getObject("id", UUID.class),
                        satz.getLong("nummer"),
                        Absendernamen.kern(satz.getString("absender")),
                        satz.getString("besitz"),
                        titel,
                        satz.getObject("tag", LocalDate.class),
                        kopf.get()));
    }
}
