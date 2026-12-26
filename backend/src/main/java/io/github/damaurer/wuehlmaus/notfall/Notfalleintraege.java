package io.github.damaurer.wuehlmaus.notfall;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.notfall.Notfallregeln.Merkmale;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Die Tabellen {@code notfallmappe} und {@code notfalleintrag}, und was in die Mappe gehören könnte. Es gelten die Rechte des
 * Aufrufers.
 */
@Component
class Notfalleintraege {

    enum Wunsch {
        /** Die App entscheidet */
        OFFEN,
        AUFNEHMEN,
        AUSSCHLIESSEN
    }

    /**
     * @param zugangsdaten wo sie liegen, nie sie selbst
     * @param haushalt der Teil der Person steht auch in der Mappe des Haushalts
     */
    record Einrichtung(
            @Nullable String zugangsdaten, @Nullable String hinweise, boolean haushalt) {}

    /**
     * @param thema fehlt, wenn das gilt, was die App erkennt
     * @param beschraenkt auch wenn das Dokument beschränkt ist
     */
    record Stand(Wunsch wunsch, @Nullable Notfallthema thema, boolean kopie, boolean beschraenkt) {}

    /**
     * @param eigenes gehört der Person oder allen gemeinsam
     * @param fremdes gehört nur anderen
     * @param ibans des eigenen Kontos, wie sie im Dokument stehen
     */
    record Kandidat(
            UUID id,
            Merkmale merkmale,
            @Nullable LocalDate datum,
            boolean beschraenkt,
            boolean eigenes,
            boolean fremdes,
            boolean kontoexport,
            List<String> ibans,
            Stand stand) {

        /** Nur die Person selbst kann das einschalten, und nur bei dem, was ihr gehört. */
        boolean zurueckgehalten() {
            return beschraenkt && !(eigenes && stand.beschraenkt());
        }

        boolean istKontoauszug() {
            return kontoexport || Notfallregeln.KONTOAUSZUG.equals(merkmale.art());
        }
    }

    /** Mehr Zeichen braucht es für eine Überschrift nicht. */
    private static final int ZEICHEN = 700;

    private static final String ABFRAGE = """
            select d.id, d.titel, d.datum, d.beschraenkt, a.name as absender, t.name as art, k.name as kategorie, v.kopf,
                   darf_loeschen(d.id, :ich) as eigenes,
                   not d.gemeinsam and exists (select from dokument_besitzer b where b.dokument_id = d.id)
                     and not exists (
                       select from dokument_besitzer b where b.dokument_id = d.id and b.person_id = :ich) as fremdes,
                   x.dokument_id is not null as kontoexport,
                   case when t.name = 'Kontoauszug' or x.dokument_id is not null then array(
                     select min(f.wert) from fakt_geltung f
                      where f.dokument_id = d.id and f.art = 'iban' and f.fremd is false group by f.vergleichswert
                     union select x.konto where x.konto <> '') else '{}' end as ibans,
                   e.wunsch, e.thema, coalesce(e.kopie, false) as kopie, coalesce(e.beschraenkt, false) as erlaubt
              from dokument d
              left join notfalleintrag e on e.dokument_id = d.id and e.person_id = :ich
              left join absender a on a.id = d.absender_id
              left join dokumenttyp t on t.id = d.dokumenttyp_id
              left join kategorie k on k.id = d.kategorie_id
              left join kontoexport x on x.dokument_id = d.id and not x.verworfen
              left join lateral (
                select left(s.text, %d) as kopf from seite s where s.dokument_id = d.id and s.nr = 1) v on true
            """.formatted(ZEICHEN);

    private final JdbcClient jdbc;

    Notfalleintraege(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Einrichtung> einrichtung(UUID ich) {
        return jdbc.sql("select zugangsdaten, hinweise, haushalt from notfallmappe where person_id = ?")
                .param(ich)
                .query(Einrichtung.class)
                .optional();
    }

    void richteEin(UUID ich, Einrichtung neu) {
        jdbc.sql("""
                        insert into notfallmappe (person_id, zugangsdaten, hinweise, haushalt)
                        values (:ich, :zugangsdaten, :hinweise, :haushalt)
                        on conflict (person_id) do update
                          set zugangsdaten = excluded.zugangsdaten, hinweise = excluded.hinweise,
                              haushalt = excluded.haushalt, geaendert_am = now()
                        """)
                .param("ich", ich)
                .param("zugangsdaten", neu.zugangsdaten())
                .param("hinweise", neu.hinweise())
                .param("haushalt", neu.haushalt())
                .update();
    }

    /** Samt allem, was die Person zu einzelnen Dokumenten gesagt hat. */
    void loeseAuf(UUID ich) {
        jdbc.sql("delete from notfallmappe where person_id = ?").param(ich).update();
    }

    /** Wer seinen Teil für den Haushalt freigegeben hat, nach Namen. Nur mit {@code Zugriff.alsDienst}. */
    List<UUID> freigegebene() {
        return jdbc.sql("""
                        select p.id from notfallmappe m join person p on p.id = m.person_id
                         where m.haushalt and p.aktiv order by lower(p.name), p.id
                        """).query(UUID.class).list();
    }

    void setze(UUID ich, UUID dokument, Stand neu) {
        if (neu.wunsch() == Wunsch.OFFEN) {
            jdbc.sql("delete from notfalleintrag where person_id = ? and dokument_id = ?")
                    .params(ich, dokument)
                    .update();
            return;
        }
        boolean hinein = neu.wunsch() == Wunsch.AUFNEHMEN;
        int gesetzt = jdbc.sql("""
                        insert into notfalleintrag (person_id, dokument_id, wunsch, thema, kopie, beschraenkt)
                        select person_id, :dokument, :wunsch, :thema, :kopie, :beschraenkt
                          from notfallmappe where person_id = :ich
                        on conflict (person_id, dokument_id) do update
                          set wunsch = excluded.wunsch, thema = excluded.thema, kopie = excluded.kopie,
                              beschraenkt = excluded.beschraenkt
                        """)
                .param("ich", ich)
                .param("dokument", dokument)
                .param("wunsch", hinein ? "aufnehmen" : "ausschliessen")
                .param("thema", hinein && neu.thema() != null ? neu.thema().gespeichert() : null)
                .param("kopie", hinein && neu.kopie())
                .param("beschraenkt", hinein && neu.beschraenkt())
                .update();
        if (gesetzt == 0) {
            throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("notfall.fehler.nichtEingerichtet"));
        }
    }

    /**
     * Alles, was in die Mappe gehören könnte, und worüber die Person schon entschieden hat, das neueste zuerst.
     *
     * @param dazu auch diese
     */
    List<Kandidat> kandidaten(UUID ich, Collection<UUID> dazu) {
        return jdbc.sql(ABFRAGE + """
                         where e.dokument_id is not null or t.name = 'Kontoauszug' or x.dokument_id is not null
                            or d.titel ~* :muster or v.kopf ~* :muster or d.id = any (:dazu)
                         order by d.datum desc nulls last, d.nummer desc
                        """)
                .param("ich", ich)
                .param("muster", Notfallregeln.VORAUSWAHL)
                .param("dazu", dazu.toArray(UUID[]::new))
                .query(Notfalleintraege::lies)
                .list();
    }

    /** Auch zu Dokumenten, die nicht hineinzugehören scheinen. */
    List<Kandidat> zu(UUID ich, Set<UUID> dokumente) {
        return jdbc.sql(ABFRAGE + " where d.id = any (:dokumente)")
                .param("ich", ich)
                .param("dokumente", dokumente.toArray(UUID[]::new))
                .query(Notfalleintraege::lies)
                .list();
    }

    private static Kandidat lies(ResultSet satz, int zeile) throws SQLException {
        String kopf = satz.getString("kopf");
        String wunsch = satz.getString("wunsch");
        Array ibans = satz.getArray("ibans");
        return new Kandidat(
                satz.getObject("id", UUID.class),
                new Merkmale(
                        satz.getString("art"),
                        satz.getString("absender"),
                        satz.getString("kategorie"),
                        satz.getString("titel"),
                        kopf == null ? "" : kopf),
                satz.getObject("datum", LocalDate.class),
                satz.getBoolean("beschraenkt"),
                satz.getBoolean("eigenes"),
                satz.getBoolean("fremdes"),
                satz.getBoolean("kontoexport"),
                Arrays.asList((String[]) ibans.getArray()),
                new Stand(
                        wunsch == null
                                ? Wunsch.OFFEN
                                : wunsch.equals("aufnehmen") ? Wunsch.AUFNEHMEN : Wunsch.AUSSCHLIESSEN,
                        Notfallthema.aus(satz.getString("thema")),
                        satz.getBoolean("kopie"),
                        satz.getBoolean("erlaubt")));
    }
}
