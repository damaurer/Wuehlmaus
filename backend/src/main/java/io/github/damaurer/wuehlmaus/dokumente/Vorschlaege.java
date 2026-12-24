package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Einordnungen.Einordnung;
import java.time.LocalTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Einordnungen, bei denen man sich noch umentscheiden kann. Sie wirken schon. Nach der Frist gelten sie als
 * angenommen, ohne dass jemand etwas tun muss. Die Entscheidung einer Person gilt für alle.
 */
@Component
public class Vorschlaege implements Auftragsart {

    static final String NAME = "vorschlaege_annehmen";

    static final int JE_SEITE = 50;

    /** Mehr lässt sich in der Oberfläche nicht auf einmal wählen. */
    private static final int HOECHSTENS = 2 * JE_SEITE;

    /** Für Abfragen mit den Parametern {@code ich}, {@code besitzer} und {@code jetzt}. */
    static final String WELCHE = " from dokument d join zuordnung z on z.dokument_id = d.id where " + Dokumente.SICHTBAR
            + " and " + Dokumente.GEHOERT + " and " + Einordnungen.OFFEN;

    /** @param ordner Namen, der oberste zuerst */
    public record Vorschlag(Dokument dokument, List<String> ordner, Einordnung einordnung) {}

    /** @param unsicher so viele davon sind es */
    public record Anzahl(long offen, long unsicher) {}

    public record Vorschlagsliste(Anzahl anzahl, List<Vorschlag> vorschlaege) {}

    /**
     * Ein Dokument, wie die Person es gerade vor sich hat.
     *
     * @param einordnung deren Id, fehlt, wenn es noch keine gab
     */
    public record Auswahl(long nummer, @Nullable UUID einordnung) {}

    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;
    private final Dokumente dokumente;
    private final Einordnungen einordnungen;

    Vorschlaege(JdbcClient jdbc, TransactionTemplate transaktion, Dokumente dokumente, Einordnungen einordnungen) {
        this.jdbc = jdbc;
        this.transaktion = transaktion;
        this.dokumente = dokumente;
        this.einordnungen = einordnungen;
    }

    /**
     * Erst die unsicheren, sonst die mit der kürzesten Frist zuerst.
     *
     * @param besitzer nur Dokumente dieser Person samt den gemeinsamen, {@code null} für alle
     * @param seite beginnt bei 0
     */
    public Vorschlagsliste liste(UUID ich, @Nullable UUID besitzer, int seite) {
        List<UUID> ids = jdbc.sql("select d.id" + WELCHE
                        + " order by z.unsicher desc, z.frist_bis, d.nummer limit :anzahl offset :ab")
                .param("ich", ich)
                .param("besitzer", besitzer)
                .param("jetzt", einordnungen.jetzt())
                .param("anzahl", JE_SEITE)
                .param("ab", (long) Math.max(seite, 0) * JE_SEITE)
                .query(UUID.class)
                .list();
        record Ort(UUID id, String[] ordner) {}
        Map<UUID, List<String>> orte = jdbc
                .sql("select id, ordnerpfad(ordner_id) as ordner from dokument where id = any (?)")
                .param(ids.toArray(UUID[]::new))
                .query((satz, nr) -> new Ort(satz.getObject("id", UUID.class), (String[])
                        satz.getArray("ordner").getArray()))
                .list()
                .stream()
                .collect(Collectors.toMap(Ort::id, ort -> List.of(ort.ordner())));
        Map<UUID, Dokument> gefunden =
                dokumente.finde(ich, ids).stream().collect(Collectors.toMap(Dokument::id, Function.identity()));
        Map<UUID, Einordnung> jetzige = einordnungen.zu(ids);
        return new Vorschlagsliste(
                anzahl(ich, besitzer),
                ids.stream()
                        .filter(id -> gefunden.containsKey(id) && jetzige.containsKey(id))
                        .map(id -> new Vorschlag(gefunden.get(id), orte.get(id), jetzige.get(id)))
                        .toList());
    }

    /** @param besitzer wie bei {@link #liste} */
    public Anzahl anzahl(UUID ich, @Nullable UUID besitzer) {
        return jdbc.sql("select count(*) as offen, count(*) filter (where z.unsicher) as unsicher" + WELCHE)
                .param("ich", ich)
                .param("besitzer", besitzer)
                .param("jetzt", einordnungen.jetzt())
                .query(Anzahl.class)
                .single();
    }

    /**
     * Bleibt so, wie es ist. Hat schon jemand entschieden, ändert sich nichts. Wirft {@link Abgelehnt}, wenn ein
     * Dokument inzwischen anders eingeordnet ist, dann gilt keine der Bestätigungen.
     */
    public void bestaetige(UUID ich, List<Auswahl> auswahl) {
        record Gemeint(UUID dokument, @Nullable UUID einordnung) {}
        List<Gemeint> gemeint = pruefe(auswahl).stream()
                .map(eines -> new Gemeint(dokumente.finde(ich, eines.nummer()).id(), eines.einordnung()))
                .toList();
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            gemeint.forEach(eines -> bestaetige(ich, eines.dokument(), eines.einordnung()));
            return null;
        }));
    }

    /** Läuft in einer Transaktion mit {@code Zugriff.alsDienst}. Ob die Person das darf, prüft der Aufrufer. */
    void bestaetige(UUID ich, UUID dokument, @Nullable UUID einordnung) {
        boolean geaendert = jdbc.sql("""
                                update zuordnung set zustand = 'bestaetigt', person_id = :ich, entschieden_am = :jetzt
                                 where id = :id and dokument_id = :dokument and zustand in ('vorgeschlagen', 'automatisch')
                                """)
                        .param("ich", ich)
                        .param("jetzt", einordnungen.jetzt())
                        .param("id", einordnung)
                        .param("dokument", dokument)
                        .update()
                == 1;
        if (geaendert) {
            jdbc.sql("""
                            insert into protokoll (person_id, art, nachher)
                            select ?, 'einordnung_bestaetigt',
                                   jsonb_build_object('dokument', nummer, 'ordner', ordner_id)
                              from dokument where id = ?
                            """).params(ich, dokument).update();
        } else if (!jdbc.sql("select exists (select from zuordnung"
                        + " where id = ? and dokument_id = ? and zustand <> 'ersetzt')")
                .params(einordnung, dokument)
                .query(Boolean.class)
                .single()) {
            throw veraltet();
        }
    }

    /** Nach Nummern, damit zwei Vorgänge nicht über Kreuz aufeinander warten. */
    static List<Auswahl> pruefe(@Nullable List<Auswahl> auswahl) {
        if (auswahl == null || auswahl.isEmpty() || auswahl.size() > HOECHSTENS) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("vorschlag.fehler.anzahl", "hoechstens", HOECHSTENS));
        }
        return auswahl.stream()
                .distinct()
                .sorted(Comparator.comparingLong(Auswahl::nummer))
                .toList();
    }

    /** Die Oberfläche soll neu laden, nachfragen hilft hier nicht. */
    static Abgelehnt veraltet() {
        return new Abgelehnt(HttpStatus.PRECONDITION_FAILED, Text.von("vorschlag.fehler.inzwischenGeaendert"));
    }

    @Override
    public String name() {
        return NAME;
    }

    /** Bis dahin zählen abgelaufene schon überall als angenommen, siehe {@link Einordnungen}. */
    @Override
    public Optional<LocalTime> taeglichUm() {
        return Optional.of(LocalTime.of(0, 15));
    }

    @Override
    public Abschluss fuehreAus(Auftrag auftrag) {
        return this::nimmAbgelaufeneAn;
    }

    private void nimmAbgelaufeneAn() {
        jdbc.sql("""
                        with angenommen as (
                          update zuordnung set zustand = 'automatisch', entschieden_am = frist_bis
                           where zustand = 'vorgeschlagen' and frist_bis <= ? returning dokument_id, ordner_id)
                        insert into protokoll (art, nachher)
                        select 'einordnung_angenommen', jsonb_build_object('dokument', d.nummer, 'ordner', a.ordner_id)
                          from angenommen a join dokument d on d.id = a.dokument_id
                        """).param(einordnungen.jetzt()).update();
    }
}
