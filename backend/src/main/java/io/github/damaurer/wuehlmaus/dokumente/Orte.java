package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Wo Papier liegen kann: Wohnung, Raum, Schrank, Ordner und was es sonst gibt, beliebig ineinander. Alle Personen
 * sehen und ändern denselben Baum. Was an einem Ort liegt, steht in {@link Papieroriginale}.
 */
@Component
public class Orte {

    /** Steht kleingeschrieben in der Datenbank. */
    public enum Ortsart {
        ORT,
        RAUM,
        SCHRANK,
        FACH,
        ORDNER,
        REGISTER,
        KISTE,
        SONSTIGES
    }

    /**
     * @param nummer steht auf seinem Etikett und bleibt deshalb für immer gleich, siehe {@link Etiketten}
     * @param elternId worin er steht, fehlt ganz oben
     */
    public record Ort(UUID id, long nummer, @Nullable UUID elternId, String name, Ortsart art) {}

    /** Mehr gibt es in keinem Haushalt, und am Handy muss es noch zu lesen sein. */
    static final int EBENEN_HOECHSTENS = 10;

    private static final int NAME_HOECHSTENS = 60;

    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;

    Orte(JdbcClient jdbc, TransactionTemplate transaktion) {
        this.jdbc = jdbc;
        this.transaktion = transaktion;
    }

    /** Nach dem Namen, Zahlen darin nach ihrem Wert. Jeder steht nach dem, worin er liegt, aber nicht direkt danach. */
    public List<Ort> alle() {
        return jdbc.sql("""
                        with recursive baum as (
                          select id, nummer, eltern_id, name, art, 1 as ebene from ort
                           where eltern_id is null and entfernt_am is null
                          union all
                          select o.id, o.nummer, o.eltern_id, o.name, o.art, b.ebene + 1
                            from baum b join ort o on o.eltern_id = b.id and o.entfernt_am is null)
                        select * from baum
                         order by ebene, lower(regexp_replace(name, '\\d.*', '')),
                                  cast(substring(name from '\\d+') as numeric) nulls first, lower(name), id
                        """).query(Orte::lies).list();
    }

    /** @throws NichtGefunden auch, wenn es ihn einmal gab und ihn jemand entfernt hat */
    Ort finde(long nummer) {
        return jdbc.sql("select * from ort where nummer = ? and entfernt_am is null")
                .param(nummer)
                .query(Orte::lies)
                .optional()
                .orElseThrow(NichtGefunden::new);
    }

    /** Namen der Orte, der äußerste zuerst, er selbst zuletzt. */
    List<String> pfad(UUID id) {
        return jdbc.sql("select unnest(ortspfad(?))")
                .param(id)
                .query(String.class)
                .list();
    }

    private static Ort lies(ResultSet satz, int nr) throws SQLException {
        return new Ort(
                satz.getObject("id", UUID.class),
                satz.getLong("nummer"),
                satz.getObject("eltern_id", UUID.class),
                satz.getString("name"),
                Ortsart.valueOf(satz.getString("art").toUpperCase(Locale.ROOT)));
    }

    /** @param eltern {@code null} für die oberste Ebene */
    public void legeAn(UUID ich, @Nullable UUID eltern, @Nullable String name, @Nullable Ortsart art) {
        String gueltig = gueltig(name);
        mitEindeutigemNamen(() -> {
            if (eltern != null) {
                halteFest(eltern);
                int ebene = jdbc.sql("select cardinality(ortspfad(?))")
                        .param(eltern)
                        .query(Integer.class)
                        .single();
                if (ebene >= EBENEN_HOECHSTENS) {
                    throw new Abgelehnt(
                            HttpStatus.BAD_REQUEST,
                            Text.von("ort.fehler.zuVieleEbenen", "hoechstens", EBENEN_HOECHSTENS));
                }
            }
            UUID id = jdbc.sql("insert into ort (eltern_id, name, art) values (cast(? as uuid), ?, ?) returning id")
                    .params(eltern, gueltig, gespeichert(art))
                    .query(UUID.class)
                    .single();
            protokolliere(ich, "ort_angelegt", id, null, gueltig);
            return null;
        });
    }

    /** Der neue Name gilt gleich bei allen Dokumenten, die dort liegen. */
    public void aendere(UUID ich, UUID id, @Nullable String name, @Nullable Ortsart art) {
        String gueltig = gueltig(name);
        mitEindeutigemNamen(() -> {
            String bisher = sperre(id);
            jdbc.sql("update ort set name = ?, art = ? where id = ?")
                    .params(gueltig, gespeichert(art), id)
                    .update();
            protokolliere(ich, "ort_geaendert", id, bisher, gueltig);
            return null;
        });
    }

    /**
     * Danach lässt sich dort nichts mehr ablegen. Der Ort bleibt in der Datenbank, denn vielleicht liegt dort laut
     * Wühlmaus noch etwas, das die Person nicht sehen darf. Das darf sie auch hier nicht erfahren.
     *
     * @param bestaetigt die Person weiß, dass dort noch Dokumente liegen. Sonst wird sie gefragt, mit der Zahl
     *     derer, die sie sehen darf
     */
    public void entferne(UUID ich, UUID id, boolean bestaetigt) {
        alsDienst(() -> {
            String name = sperre(id);
            if (jdbc.sql("select exists (select from ort where eltern_id = ? and entfernt_am is null)")
                    .param(id)
                    .query(Boolean.class)
                    .single()) {
                throw new Abgelehnt(HttpStatus.PRECONDITION_FAILED, Text.von("ort.fehler.nichtLeer", "name", name));
            }
            long dokumente = jdbc.sql(
                            "select count(*) from original o join dokument d on d.id = o.dokument_id where o.ort_id = :ort and "
                                    + Dokumente.SICHTBAR)
                    .param("ort", id)
                    .param("ich", ich)
                    .query(Long.class)
                    .single();
            if (dokumente > 0 && !bestaetigt) {
                throw new Abgelehnt(
                        HttpStatus.CONFLICT, Text.von("ort.fehler.inVerwendung", "name", name, "anzahl", dokumente));
            }
            jdbc.sql("update ort set entfernt_am = now() where id = ?")
                    .param(id)
                    .update();
            // Was hierher gehörte, gehört jetzt nirgends mehr hin.
            jdbc.sql("delete from papierregel where ort_id = ?").param(id).update();
            protokolliere(ich, "ort_entfernt", id, name, null);
            return null;
        });
    }

    /**
     * Bis zum Ende der Transaktion entfernt ihn niemand. Nur mit {@code Zugriff.alsDienst}.
     *
     * @throws NichtGefunden auch, wenn er schon entfernt ist
     */
    void halteFest(UUID id) {
        jdbc.sql("select id from ort where id = ? and entfernt_am is null for share")
                .param(id)
                .query(UUID.class)
                .optional()
                .orElseThrow(NichtGefunden::new);
    }

    boolean gibtEs(UUID id) {
        return jdbc.sql("select exists (select from ort where id = ? and entfernt_am is null)")
                .param(id)
                .query(Boolean.class)
                .single();
    }

    /** @return sein Name */
    private String sperre(UUID id) {
        return jdbc.sql("select name from ort where id = ? and entfernt_am is null for update")
                .param(id)
                .query(String.class)
                .optional()
                .orElseThrow(NichtGefunden::new);
    }

    private void protokolliere(UUID ich, String art, UUID ort, @Nullable String vorher, @Nullable String nachher) {
        jdbc.sql("""
                        insert into protokoll (person_id, art, vorgang_id, vorher, nachher)
                        values (?, ?, ?, nullif(jsonb_build_object('ort', ?::text), '{"ort": null}'),
                                nullif(jsonb_build_object('ort', ?::text), '{"ort": null}'))
                        """).params(ich, art, ort, vorher, nachher).update();
    }

    private static String gespeichert(@Nullable Ortsart art) {
        return (art == null ? Ortsart.SONSTIGES : art).name().toLowerCase(Locale.ROOT);
    }

    private static String gueltig(@Nullable String eingabe) {
        String name = eingabe == null
                ? ""
                : eingabe.replaceAll("[\\p{Cntrl}\\s]+", " ").strip();
        if (name.isEmpty() || name.length() > NAME_HOECHSTENS) {
            throw new Abgelehnt(
                    HttpStatus.BAD_REQUEST, Text.von("ort.fehler.nameLaenge", "hoechstens", NAME_HOECHSTENS));
        }
        return name;
    }

    private void mitEindeutigemNamen(Supplier<@Nullable Void> arbeit) {
        try {
            alsDienst(arbeit);
        } catch (DuplicateKeyException e) {
            throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("ort.fehler.nameVergeben"));
        }
    }

    private void alsDienst(Supplier<@Nullable Void> arbeit) {
        Zugriff.alsDienst(() -> transaktion.execute(status -> arbeit.get()));
    }
}
