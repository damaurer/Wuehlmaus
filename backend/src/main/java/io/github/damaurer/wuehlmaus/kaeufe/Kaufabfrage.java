package io.github.damaurer.wuehlmaus.kaeufe;

import io.github.damaurer.wuehlmaus.kaeufe.Kaufregeln.Merkmale;
import io.github.damaurer.wuehlmaus.kaeufe.Kaufwuensche.Kaufstand;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Holt, was ein Kauf oder eine Unterlage dazu sein könnte. Was die Person sehen darf, prüft {@link Kaeufe}. */
@Component
class Kaufabfrage {

    /** @param tag an dem gekauft wurde, soweit das Dokument es sagt */
    record Kandidat(UUID id, Merkmale merkmale, @Nullable LocalDate tag, Kaufstand stand) {}

    /** @param vomBild den Text hat die Texterkennung abgelesen */
    record Garantieseite(UUID dokument, int nummer, String text, boolean vomBild) {}

    /** Die Zeile aus {@code kaufunterlage}. */
    record Entscheidung(UUID kauf, UUID unterlage, boolean passt) {}

    /** Mehr Zeichen braucht es nicht, um zu erkennen, was gekauft wurde. */
    private static final int ZEICHEN = 3000;

    /** Bei E-Rechnungen steht das alles schon fest, bevor das LLM sie eingeordnet hat. Gutschriften sind kein Kauf. */
    private static final String ABFRAGE = """
            select * from (
              select d.id, d.titel, %s, w.wunsch is not null as entschieden,
                     coalesce(t.name, case when r.dokument_id is not null then 'Rechnung' end) as art,
                     coalesce(r.tag, d.datum) as tag,
                     coalesce(r.gutschrift, false) as gutschrift,
                     (select left(string_agg(left(s.text, %d), E'\\n' order by s.nr), %d)
                        from seite s where s.dokument_id = d.id and s.nr <= 2) as text
                from dokument d
                left join kauf w on w.dokument_id = d.id
                left join dokumenttyp t on t.id = d.dokumenttyp_id
                left join (
                  select e.dokument_id, e.gutschrift,
                         min(angabe ->> 'vergleichswert')
                           filter (where angabe ->> 'feld' = 'RECHNUNGSDATUM')::date as tag
                    from erechnung e cross join jsonb_array_elements(e.angaben) angabe
                   group by 1, 2) r on r.dokument_id = d.id) alle
            """.formatted(Kaufwuensche.SPALTEN, ZEICHEN, ZEICHEN);

    private final JdbcClient jdbc;

    Kaufabfrage(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Alle, in denen ein Kauf stehen könnte, auch ausgeschlossene, der neueste zuerst. */
    List<Kandidat> belege() {
        return jdbc.sql(ABFRAGE + """
                         where entschieden or not gutschrift and art in ('Rechnung', 'Quittung', 'Vertrag')
                         order by coalesce(gekauft_am, tag) desc nulls last, id
                        """).query(Kaufabfrage::lies).list();
    }

    Kandidat zu(UUID dokument) {
        return jdbc.sql(ABFRAGE + " where id = ?")
                .param(dokument)
                .query(Kaufabfrage::lies)
                .single();
    }

    /** Alle, die eine Unterlage sein könnten, und was jemand als solche zugeordnet hat. */
    List<Kandidat> unterlagen() {
        return jdbc.sql(ABFRAGE + """
                         where id in (
                           select dokument_id from kaufunterlage
                           union select id from dokument where titel ~* :unterlage
                           union select dokument_id from seite where nr = 1 and left(text, 400) ~* :unterlage)
                         order by titel, id
                        """)
                .param("unterlage", Kaufregeln.UNTERLAGE)
                .query(Kaufabfrage::lies)
                .list();
    }

    List<Entscheidung> entscheidungen() {
        return jdbc.sql("select kauf_id, dokument_id, passt from kaufunterlage")
                .query((satz, zeile) -> new Entscheidung(
                        satz.getObject("kauf_id", UUID.class),
                        satz.getObject("dokument_id", UUID.class),
                        satz.getBoolean("passt")))
                .list();
    }

    /** Die Seiten, auf denen etwas von einer Garantie steht. */
    List<Garantieseite> garantieseiten(Collection<UUID> dokumente) {
        return jdbc.sql("""
                        select dokument_id, nr, text, gewinnung in ('texterkennung', 'textebene_scan') as vom_bild
                          from seite
                         where dokument_id = any (?) and text ~* 'garantie|gewährleistung'
                         order by dokument_id, nr
                        """)
                .param(dokumente.toArray(UUID[]::new))
                .query((satz, zeile) -> new Garantieseite(
                        satz.getObject("dokument_id", UUID.class),
                        satz.getInt("nr"),
                        satz.getString("text"),
                        satz.getBoolean("vom_bild")))
                .list();
    }

    private static Kandidat lies(ResultSet satz, int zeile) throws SQLException {
        String text = satz.getString("text");
        return new Kandidat(
                satz.getObject("id", UUID.class),
                new Merkmale(satz.getString("art"), satz.getString("titel"), text == null ? "" : text),
                satz.getObject("tag", LocalDate.class),
                Kaufwuensche.lies(satz));
    }
}
