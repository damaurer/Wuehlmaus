package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import io.github.damaurer.wuehlmaus.ablage.Bereiche;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Das einzige Schema, nach dem Dokumente im Archiv liegen: Bereich, Besitzer, Kategorie, Jahr, zum Beispiel
 * {@code Archiv/Erika/Steuern/2024}. Nur mit {@code Zugriff.alsDienst}.
 *
 * <p>Der Bereich steht nicht in der Tabelle {@code ordner}, er folgt aus der Beschränkung des Dokuments.
 */
@Component
public class Ordnerschema {

    /** Hier legt man neue Dateien hinein. */
    public static final Ablagepfad EINGANG = new Ablagepfad("Eingang");

    /** Hier liegen Dateien, solange ihr Dokument keinem Ordner zugeordnet ist. */
    static final Ablagepfad INTERN = new Ablagepfad("Intern");

    /** Hier liegen E-Mails, aus denen Dokumente entstanden sind, so wie sie ankamen. */
    public static final Ablagepfad NACHRICHTEN = INTERN.mit("Nachrichten");

    /** Hier liegen E-Mails, die jemand mit der Wühlmaus verschickt hat, samt Anhängen. */
    public static final Ablagepfad VERSCHICKT = INTERN.mit("Verschickt");

    /** Hier liegen Dateien, deren Inhalt es schon gibt. */
    static final Ablagepfad DUPLIKATE = new Ablagepfad("Duplikate");

    static final String OFFEN = Bereiche.OFFEN;
    static final String BESCHRAENKT = Bereiche.BESCHRAENKT;
    static final String GEMEINSAM = "Gemeinsam";
    static final String OHNE_JAHR = "Ohne Jahr";

    private final JdbcClient jdbc;

    Ordnerschema(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Welchem Jahr ein Dokument zugeordnet ist, leer, wenn sich keines bestimmen lässt.
     *
     * @param datum das im Dokument steht
     * @param betroffenes Jahr, um das es darin geht. Zählt nur bei Steuern, sonst wird es nicht beachtet
     */
    public Optional<Integer> jahr(UUID kategorie, @Nullable LocalDate datum, @Nullable Integer betroffenes) {
        boolean nachBetroffenem = jdbc.sql("select nach_betroffenem_jahr from kategorie where id = ?")
                .param(kategorie)
                .query(Boolean.class)
                .single();
        return nachBetroffenem && betroffenes != null
                ? Optional.of(betroffenes)
                : Optional.ofNullable(datum).map(LocalDate::getYear);
    }

    /**
     * Der Ordner für diese Angaben. Fehlt er, entsteht er samt den Ordnern darüber. In derselben Transaktion
     * darf vorher kein Dokument abgelegt worden sein, siehe docs/entwicklung.md.
     *
     * @param besitzer {@code null}, wenn es mehreren gehört oder allen
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID ordner(@Nullable UUID besitzer, UUID kategorie, @Nullable Integer jahr) {
        UUID oben = besitzer == null ? gemeinsam() : ordnerVon(besitzer);
        UUID darunter = findeOderLegeAn(
                () -> jdbc.sql("select id from ordner where eltern_id = ? and kategorie_id = ?")
                        .params(oben, kategorie)
                        .query(UUID.class)
                        .optional(),
                () -> legeAn(oben, name("kategorie", kategorie), null, kategorie));
        String name = jahresordner(jahr);
        return findeOderLegeAn(
                () -> jdbc.sql("select id from ordner where eltern_id = ? and name = ?")
                        .params(darunter, name)
                        .query(UUID.class)
                        .optional(),
                () -> legeAn(darunter, name, null, null));
    }

    /**
     * Ob nicht alle sehen dürften, was nach diesen Angaben abgelegt wird. Fehlt der Ordner noch, zählt der
     * nächste vorhandene darüber.
     */
    boolean beschraenkt(@Nullable UUID besitzer, UUID kategorie, @Nullable Integer jahr) {
        return jdbc.sql("""
                        with besitz as (
                          select id, beschraenkt from ordner
                           where eltern_id is null
                             and case when cast(:besitzer as uuid) is null then person_id is null and name = :gemeinsam
                                      else person_id = cast(:besitzer as uuid) end),
                        darunter as (
                          select o.id, o.beschraenkt from ordner o join besitz b on o.eltern_id = b.id
                           where o.kategorie_id = :kategorie)
                        select coalesce(
                          (select o.beschraenkt from ordner o join darunter d on o.eltern_id = d.id where o.name = :jahr),
                          (select beschraenkt from darunter), (select beschraenkt from besitz), false)
                        """)
                .param("besitzer", besitzer)
                .param("gemeinsam", GEMEINSAM)
                .param("kategorie", kategorie)
                .param("jahr", jahresordner(jahr))
                .query(Boolean.class)
                .single();
    }

    /** Wo die Datei eines zugeordneten Dokuments in der Ablage hingehört, ohne ihren Namen. */
    public Ablagepfad verzeichnis(UUID dokument) {
        return verzeichnisFuer(dokument, false);
    }

    /** @param nieOffen auch wenn alle das Dokument sehen, liegt diese Datei nicht im offenen Archiv */
    Ablagepfad verzeichnisFuer(UUID dokument, boolean nieOffen) {
        record Lage(@Nullable UUID ordner, boolean beschraenkt) {}
        Lage lage = jdbc.sql("select ordner_id as ordner, beschraenkt from dokument where id = ?")
                .param(dokument)
                .query(Lage.class)
                .single();
        if (lage.ordner() == null) {
            throw new IllegalStateException("Das Dokument ist noch keinem Ordner zugeordnet");
        }
        return verzeichnis(lage.ordner(), nieOffen || lage.beschraenkt());
    }

    Ablagepfad verzeichnis(UUID ordner, boolean beschraenkt) {
        List<String> namen = jdbc.sql("""
                        with recursive kette as (
                          select name, eltern_id, 1 as ebene from ordner where id = ?
                          union all
                          select o.name, o.eltern_id, k.ebene + 1 from kette k join ordner o on o.id = k.eltern_id)
                        select name from kette order by ebene desc
                        """).param(ordner).query(String.class).list();
        Ablagepfad pfad = Ablagepfad.WURZEL.mit(beschraenkt ? BESCHRAENKT : OFFEN);
        for (String name : namen) {
            pfad = pfad.mit(name);
        }
        return pfad;
    }

    private static String jahresordner(@Nullable Integer jahr) {
        return jahr == null ? OHNE_JAHR : jahr.toString();
    }

    private UUID gemeinsam() {
        return findeOderLegeAn(
                () -> jdbc.sql("select id from ordner where eltern_id is null and person_id is null and name = ?")
                        .param(GEMEINSAM)
                        .query(UUID.class)
                        .optional(),
                () -> legeAn(null, GEMEINSAM, null, null));
    }

    private UUID ordnerVon(UUID person) {
        return findeOderLegeAn(
                () -> jdbc.sql("select id from ordner where person_id = ?")
                        .param(person)
                        .query(UUID.class)
                        .optional(),
                () -> legeAn(null, name("person", person), person, null));
    }

    /** Zwei gleichzeitige Zuordnungen legten sonst denselben Ordner zweimal an. */
    private UUID findeOderLegeAn(Supplier<Optional<UUID>> suche, Supplier<UUID> anlage) {
        return suche.get().orElseGet(() -> {
            jdbc.sql("select 1 from pg_advisory_xact_lock(hashtext('wuehlmaus.ordner'))")
                    .query(Integer.class)
                    .single();
            return suche.get().orElseGet(anlage);
        });
    }

    private UUID legeAn(@Nullable UUID eltern, String name, @Nullable UUID person, @Nullable UUID kategorie) {
        List<String> belegt = new ArrayList<>(
                jdbc.sql("select name from ordner where eltern_id is not distinct from cast(:eltern as uuid)")
                        .param("eltern", eltern)
                        .query(String.class)
                        .list());
        if (person != null) {
            belegt.add(GEMEINSAM);
        }
        return jdbc.sql("""
                        insert into ordner (eltern_id, name, person_id, kategorie_id)
                        values (cast(:eltern as uuid), :name, cast(:person as uuid), cast(:kategorie as uuid))
                        returning id
                        """)
                .param("eltern", eltern)
                .param("name", Namen.ordner(name, belegt))
                .param("person", person)
                .param("kategorie", kategorie)
                .query(UUID.class)
                .single();
    }

    private String name(String tabelle, UUID id) {
        return jdbc.sql("select name from " + tabelle + " where id = ?")
                .param(id)
                .query(String.class)
                .single();
    }
}
