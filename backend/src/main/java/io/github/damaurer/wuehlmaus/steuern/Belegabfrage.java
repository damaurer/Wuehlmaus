package io.github.damaurer.wuehlmaus.steuern;

import io.github.damaurer.wuehlmaus.steuern.Belegregeln.Merkmale;
import io.github.damaurer.wuehlmaus.steuern.Belegregeln.Urteil;
import io.github.damaurer.wuehlmaus.steuern.Belegwuensche.Belegstand;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Holt, was ein Beleg sein könnte. Den Zeilenschutz der Datenbank ergänzt {@link Steuermappen}: Es zeigt nur, was die
 * Person sehen darf.
 */
@Component
class Belegabfrage {

    /**
     * @param urteil fehlt, wenn die Regeln darin keinen Beleg erkennen
     * @param jahr für das er zählt, fehlt, wenn weder ein Mensch noch das Dokument eines nennt
     * @param vomBild den Text hat die Texterkennung abgelesen
     * @param besitz wem es gehört, leer, solange das nicht feststeht
     */
    record Kandidat(
            UUID id,
            Merkmale merkmale,
            @Nullable LocalDate tag,
            @Nullable Integer jahr,
            String besitz,
            boolean vomBild,
            Belegstand stand,
            @Nullable Urteil urteil) {}

    /** Mehr Zeichen braucht es nicht, um einen Beleg zu erkennen. */
    private static final int ZEICHEN = 3000;

    /**
     * Bei E-Rechnungen steht das alles schon fest, bevor das LLM sie eingeordnet hat. Gutschriften sind keine Ausgabe und
     * Kontoexporte keine Belege.
     */
    private static final String ABFRAGE = """
            select * from (
              select d.id, d.titel, %s, w.wunsch is not null as entschieden,
                     coalesce(a.name, r.aussteller) as absender,
                     coalesce(t.name, case when r.dokument_id is not null then 'Rechnung' end) as art,
                     k.name as kategorie,
                     coalesce(d.datum, r.tag) as tag,
                     coalesce(w.jahr, d.jahr, extract(year from coalesce(d.datum, r.tag)))::int as abgelegt,
                     case when d.gemeinsam then 'gemeinsam' else coalesce(b.personen, '') end as besitz,
                     coalesce(r.gutschrift, false) or exists (
                       select from kontoexport x where x.dokument_id = d.id and not x.verworfen) as kein_beleg,
                     exists (select from seite s where s.dokument_id = d.id and s.nr <= 2
                       and s.gewinnung in ('texterkennung', 'textebene_scan')) as vom_bild,
                     (select left(string_agg(left(s.text, %d), E'\\n' order by s.nr), %d)
                        from seite s where s.dokument_id = d.id and s.nr <= 2) as text
                from dokument d
                left join steuerbeleg w on w.dokument_id = d.id
                left join absender a on a.id = d.absender_id
                left join dokumenttyp t on t.id = d.dokumenttyp_id
                left join kategorie k on k.id = d.kategorie_id
                left join (select dokument_id, string_agg(person_id::text, ' ' order by person_id) as personen
                             from dokument_besitzer group by 1) b on b.dokument_id = d.id
                left join (
                  select e.dokument_id, e.gutschrift,
                         min(angabe ->> 'wert') filter (where angabe ->> 'feld' = 'AUSSTELLER') as aussteller,
                         min(angabe ->> 'vergleichswert')
                           filter (where angabe ->> 'feld' = 'RECHNUNGSDATUM')::date as tag
                    from erechnung e cross join jsonb_array_elements(e.angaben) angabe
                   group by 1, 2) r on r.dokument_id = d.id) alle
            """.formatted(Belegwuensche.SPALTEN, ZEICHEN, ZEICHEN);

    private final JdbcClient jdbc;

    Belegabfrage(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Alle, die für diese Jahre zählen könnten, auch solche ohne Urteil. */
    List<Kandidat> zu(int von, int bis) {
        // Laut Überschrift kann es für ein anderes Jahr sein, als es abgelegt ist.
        return jdbc.sql(ABFRAGE + """
                         where abgelegt between ? and ?
                           and (entschieden or not kein_beleg
                                and (art is null
                                     or art not in ('Vertrag', 'Lohnabrechnung', 'Kontoauszug', 'Mahnung', 'Bescheid')))
                         order by tag nulls last, id
                        """).params(von - 1, bis + 1).query(Belegabfrage::lies).list().stream()
                .filter(eines -> eines.jahr() != null && eines.jahr() >= von && eines.jahr() <= bis)
                .toList();
    }

    Kandidat zu(UUID dokument) {
        return jdbc.sql(ABFRAGE + " where id = ?")
                .param(dokument)
                .query(Belegabfrage::lies)
                .single();
    }

    /** Die Jahre, aus denen es Dokumente gibt, das neueste zuerst. */
    List<Integer> jahre(int hoechstens) {
        return jdbc.sql("""
                        select distinct coalesce(w.jahr, d.jahr, extract(year from d.datum))::int as jahr
                          from dokument d left join steuerbeleg w on w.dokument_id = d.id
                         where coalesce(w.jahr, d.jahr, extract(year from d.datum)) between 1990 and ?
                         order by jahr desc limit 20
                        """).param(hoechstens).query(Integer.class).list();
    }

    private static Kandidat lies(ResultSet satz, int zeile) throws SQLException {
        Belegstand stand = Belegwuensche.lies(satz);
        String text = satz.getString("text");
        Merkmale merkmale = new Merkmale(
                satz.getString("art"),
                satz.getString("absender"),
                satz.getString("kategorie"),
                satz.getString("titel"),
                text == null ? "" : text);
        return new Kandidat(
                satz.getObject("id", UUID.class),
                merkmale,
                satz.getObject("tag", LocalDate.class),
                stand.jahr() != null
                        ? stand.jahr()
                        : Belegregeln.jahr(merkmale).orElse(satz.getObject("abgelegt", Integer.class)),
                satz.getString("besitz"),
                satz.getBoolean("vom_bild"),
                stand,
                satz.getBoolean("kein_beleg")
                        ? null
                        : Belegregeln.urteile(merkmale).orElse(null));
    }
}
