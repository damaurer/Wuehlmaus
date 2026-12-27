package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Was die Wühlmaus aus Korrekturen lernt, zum Beispiel: Rechnungen der Stadtwerke gehören zu Energie. Jeder
 * kann die Regeln ansehen, ändern und abschalten.
 *
 * <p>Gelernt wird nur aus Dokumenten, die alle sehen dürfen, siehe {@code V32__einordnungsregel.sql}. Eine
 * gelernte Regel wirkt, solange kein von Menschen eingeordnetes Dokument ihr widerspricht. Was eine Person
 * selbst festlegt, gilt immer.
 */
@Component
public class Regeln {

    /** Steht kleingeschrieben in der Datenbank. */
    public enum Wirkung {
        KATEGORIE,
        BESITZ
    }

    public enum Regelzustand {
        WIRKT,
        /** Dokumente, für die sie gälte, haben Menschen verschieden eingeordnet. Dann hilft sie nicht. */
        UNEINIG,
        ABGESCHALTET
    }

    /**
     * @param art von Dokument, fehlt, wenn sie für alle Arten gilt
     * @param kategorie nur bei {@link Wirkung#KATEGORIE}
     * @param besitzerId fehlt bei gemeinsam
     * @param besitzer Name, fehlt bei gemeinsam
     * @param vonHand jemand hat sie selbst so festgelegt
     * @param gelerntAus Nummer des Dokuments, fehlt bei {@code vonHand}
     */
    public record Einordnungsregel(
            UUID id,
            String absender,
            @Nullable String art,
            Wirkung wirkung,
            @Nullable String kategorie,
            @Nullable UUID besitzerId,
            @Nullable String besitzer,
            Regelzustand zustand,
            boolean vonHand,
            @Nullable Long gelerntAus) {}

    /** @param person {@code null}, wenn es allen gemeinsam gehört */
    public record Besitzer(@Nullable UUID person) {}

    /** Was die Regeln zu einem Dokument sagen. Was fehlt, dazu gibt es keine. */
    public record Vorgabe(
            @Nullable UUID kategorie, @Nullable Besitzer besitzer) {

        public static final Vorgabe KEINE = new Vorgabe(null, null);
    }

    /** Wofür es keinen Beleg mehr gibt, das steht nicht in der Liste. Abgeschaltete bleiben, sonst kämen sie wieder. */
    private static final String AUFGEFUEHRT = """
             (r.von_hand or r.aktiv and r.belegt
               or not r.aktiv and (r.dokument_id is null
                 or exists (select from dokument q where q.id = r.dokument_id and not q.beschraenkt)))
            """;

    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;

    Regeln(JdbcClient jdbc, TransactionTemplate transaktion) {
        this.jdbc = jdbc;
        this.transaktion = transaktion;
    }

    /** Nach Absender. Mit {@code Zugriff.alsPerson} nur die, deren Absender die Person aus Dokumenten kennt. */
    public List<Einordnungsregel> alle() {
        return jdbc.sql("""
                        select r.id, a.name as absender, t.name as art, r.wirkung, k.name as kategorie,
                               r.person_id, p.name as besitzer, r.aktiv, r.wirkt, r.von_hand, d.nummer
                          from regel_geltung r join absender a on a.id = r.absender_id
                          left join dokumenttyp t on t.id = r.dokumenttyp_id
                          left join kategorie k on k.id = r.kategorie_id
                          left join person p on p.id = r.person_id
                          left join dokument d on d.id = r.dokument_id
                         where
                        """ + AUFGEFUEHRT + " order by lower(a.name), t.name nulls first, r.wirkung desc, r.id")
                .query((satz, nr) -> new Einordnungsregel(
                        satz.getObject("id", UUID.class),
                        satz.getString("absender"),
                        satz.getString("art"),
                        Wirkung.valueOf(satz.getString("wirkung").toUpperCase(Locale.ROOT)),
                        satz.getString("kategorie"),
                        satz.getObject("person_id", UUID.class),
                        satz.getString("besitzer"),
                        !satz.getBoolean("aktiv")
                                ? Regelzustand.ABGESCHALTET
                                : satz.getBoolean("wirkt") ? Regelzustand.WIRKT : Regelzustand.UNEINIG,
                        satz.getBoolean("von_hand"),
                        satz.getObject("nummer", Long.class)))
                .list();
    }

    /**
     * Was für ein neues Dokument gilt. Eine Regel für genau diese Art geht vor. Nur mit {@code Zugriff.alsDienst}.
     *
     * @param absender wie er im Dokument steht, auch mit anderer Rechtsform
     */
    public Vorgabe fuer(@Nullable String absender, @Nullable String art) {
        if (absender == null) {
            return Vorgabe.KEINE;
        }
        record Zeile(
                String wirkung,
                @Nullable UUID kategorieId,
                @Nullable UUID personId) {}
        List<Zeile> zeilen = jdbc.sql("""
                        select distinct on (r.wirkung) r.wirkung, r.kategorie_id, r.person_id
                          from regel_geltung r left join dokumenttyp t on t.id = r.dokumenttyp_id
                         where r.wirkt and (t.id is null or lower(t.name) = lower(:art))
                           and r.absender_id = (
                        """ + Zuordnungen.ABSENDER + ") order by r.wirkung, t.id nulls last")
                .param("art", art == null ? "" : art)
                .param("name", absender)
                .param("form", Zuordnungen.RECHTSFORM)
                .query(Zeile.class)
                .list();
        Optional<Zeile> kategorie =
                zeilen.stream().filter(z -> z.wirkung().equals("kategorie")).findFirst();
        Optional<Zeile> besitz =
                zeilen.stream().filter(z -> z.wirkung().equals("besitz")).findFirst();
        return new Vorgabe(
                kategorie.map(Zeile::kategorieId).orElse(null),
                besitz.map(zeile -> new Besitzer(zeile.personId())).orElse(null));
    }

    /**
     * Nachdem ein Mensch ein Dokument verschoben hat. Es lernt nur, was er daran geändert hat.
     *
     * <p>Eine abgeschaltete oder von Hand festgelegte Regel bleibt, wie sie ist. Ebenso eine gelernte, die ein
     * anderes Dokument noch belegt: Sagt dieses etwas anderes, sind sich die Dokumente uneinig, und sie ruht.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    void lerne(UUID dokument, boolean kategorieGeaendert, boolean besitzGeaendert) {
        if (kategorieGeaendert) {
            lerne(dokument, "kategorie", "v.kategorie_id", "null::uuid", "v.kategorie_id is not null");
        }
        if (besitzGeaendert) {
            lerne(dokument, "besitz", "null::uuid", "v.besitz[1]", "cardinality(v.besitz) <= 1");
        }
    }

    private void lerne(UUID dokument, String wirkung, String kategorie, String person, String bedingung) {
        jdbc.sql("""
                        insert into einordnungsregel as r
                               (absender_id, dokumenttyp_id, wirkung, kategorie_id, person_id, dokument_id)
                        select v.absender_id, v.dokumenttyp_id, '%s', %s, %s, v.dokument_id
                          from vorbild v
                         where v.dokument_id = :dokument and v.dokumenttyp_id is not null and %s
                        on conflict (absender_id, dokumenttyp_id, wirkung) do update
                           set kategorie_id = excluded.kategorie_id, person_id = excluded.person_id,
                               dokument_id = excluded.dokument_id
                         where r.aktiv and not r.von_hand
                           and not exists (select from regel_geltung g where g.id = r.id and g.belegt)
                        """.formatted(wirkung, kategorie, person, bedingung))
                .param("dokument", dokument)
                .update();
    }

    /**
     * Legt fest, was die Regel sagt. Danach gilt sie auch gegen Dokumente, die anders liegen.
     *
     * @param kategorie nur bei {@link Wirkung#KATEGORIE}
     * @param besitzer nur bei {@link Wirkung#BESITZ}
     * @param alleArten soll für alle Dokumente dieses Absenders gelten
     */
    public void aendere(UUID ich, UUID id, @Nullable UUID kategorie, @Nullable Besitzer besitzer, boolean alleArten) {
        Einordnungsregel regel = finde(id);
        if (regel.wirkung() == Wirkung.KATEGORIE ? kategorie == null : besitzer == null) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("vorschlag.fehler.nichtsGewaehlt"));
        }
        UUID person = regel.wirkung() == Wirkung.BESITZ ? besitzer.person() : null;
        if (person != null
                && !jdbc.sql("select exists (select from person where id = ?)")
                        .param(person)
                        .query(Boolean.class)
                        .single()) {
            throw new NichtGefunden();
        }
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            boolean belegt =
                    alleArten && jdbc.sql("""
                            select exists (select from einordnungsregel r join einordnungsregel a
                                using (absender_id, wirkung)
                             where r.id = ? and a.id <> r.id and a.dokumenttyp_id is null)
                            """).param(id).query(Boolean.class).single();
            if (belegt) {
                throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("regel.fehler.gibtEsSchon"));
            }
            jdbc.sql("""
                            update einordnungsregel
                               set kategorie_id = cast(:kategorie as uuid), person_id = cast(:person as uuid),
                                   dokumenttyp_id = case when :alleArten then null else dokumenttyp_id end,
                                   von_hand = true, dokument_id = null
                             where id = :id
                            """)
                    .param("kategorie", regel.wirkung() == Wirkung.KATEGORIE ? kategorie : null)
                    .param("person", person)
                    .param("alleArten", alleArten)
                    .param("id", id)
                    .update();
            protokolliere(ich, "regel_geaendert", id);
            return null;
        }));
    }

    /** Wer eine Regel wieder einschaltet, will sie. Sie gilt danach wie eine selbst festgelegte. */
    public void schalte(UUID ich, UUID id, boolean aktiv) {
        boolean bisher = finde(id).zustand() != Regelzustand.ABGESCHALTET;
        if (bisher == aktiv) {
            return;
        }
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            jdbc.sql(
                            aktiv
                                    ? "update einordnungsregel set aktiv = true, von_hand = true, dokument_id = null where id = ?"
                                    : "update einordnungsregel set aktiv = false where id = ?")
                    .param(id)
                    .update();
            protokolliere(ich, aktiv ? "regel_eingeschaltet" : "regel_abgeschaltet", id);
            return null;
        }));
    }

    private Einordnungsregel finde(UUID id) {
        return alle().stream()
                .filter(regel -> regel.id().equals(id))
                .findFirst()
                .orElseThrow(NichtGefunden::new);
    }

    private void protokolliere(UUID ich, String art, UUID regel) {
        jdbc.sql("insert into protokoll (person_id, art, nachher) values (?, ?, jsonb_build_object('regel', ?::uuid))")
                .params(ich, art, regel)
                .update();
    }
}
