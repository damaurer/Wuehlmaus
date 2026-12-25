package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Einordnungen.Einordnung;
import io.github.damaurer.wuehlmaus.dokumente.Protokoll.Aenderung;
import io.github.damaurer.wuehlmaus.dokumente.Verlaufsarten.Entscheidung;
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

    private static final String IM_ORDNER = " and (cast(:ordner as uuid) is null or d.ordner_id = :ordner)";

    /** @param ordner Namen, der oberste zuerst */
    public record Vorschlag(Dokument dokument, List<String> ordner, Einordnung einordnung) {}

    /** @param unsicher so viele davon sind es */
    public record Anzahl(long offen, long unsicher) {}

    /**
     * Ein Ordner, in dem es etwas durchzusehen gibt.
     *
     * @param ordner Namen, der oberste zuerst
     * @param offen so viele Vorschläge liegen darin
     */
    public record Vorschlagsordner(UUID id, List<String> ordner, long offen) {}

    /** @param ordner alle mit offenen Vorschlägen, auch wenn die Liste nur einen davon zeigt */
    public record Vorschlagsliste(Anzahl anzahl, List<Vorschlagsordner> ordner, List<Vorschlag> vorschlaege) {}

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
    private final Protokoll protokoll;

    Vorschlaege(
            JdbcClient jdbc,
            TransactionTemplate transaktion,
            Dokumente dokumente,
            Einordnungen einordnungen,
            Protokoll protokoll) {
        this.protokoll = protokoll;
        this.jdbc = jdbc;
        this.transaktion = transaktion;
        this.dokumente = dokumente;
        this.einordnungen = einordnungen;
    }

    /**
     * Erst die unsicheren, sonst die mit der kürzesten Frist zuerst.
     *
     * @param besitzer nur Dokumente dieser Person samt den gemeinsamen, {@code null} für alle
     * @param ordner nur, was darin liegt, {@code null} für alle
     * @param seite beginnt bei 0
     */
    public Vorschlagsliste liste(UUID ich, @Nullable UUID besitzer, @Nullable UUID ordner, int seite) {
        List<UUID> ids = jdbc.sql("select d.id" + WELCHE + IM_ORDNER
                        + " order by z.unsicher desc, z.frist_bis, d.nummer limit :anzahl offset :ab")
                .param("ich", ich)
                .param("besitzer", besitzer)
                .param("ordner", ordner)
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
                anzahl(ich, besitzer, ordner),
                ordner(ich, besitzer),
                ids.stream()
                        .filter(id -> gefunden.containsKey(id) && jetzige.containsKey(id))
                        .map(id -> new Vorschlag(gefunden.get(id), orte.get(id), jetzige.get(id)))
                        .toList());
    }

    /** @param besitzer wie bei {@link #liste} */
    public Anzahl anzahl(UUID ich, @Nullable UUID besitzer) {
        return anzahl(ich, besitzer, null);
    }

    private List<Vorschlagsordner> ordner(UUID ich, @Nullable UUID besitzer) {
        return jdbc.sql(
                        "select ordner_id, ordnerpfad(ordner_id) as ordner, offen from (select d.ordner_id, count(*) as offen"
                                + WELCHE + " group by d.ordner_id) order by ordner")
                .param("ich", ich)
                .param("besitzer", besitzer)
                .param("jetzt", einordnungen.jetzt())
                .query((satz, nr) -> new Vorschlagsordner(
                        satz.getObject("ordner_id", UUID.class),
                        List.of((String[]) satz.getArray("ordner").getArray()),
                        satz.getLong("offen")))
                .list();
    }

    private Anzahl anzahl(UUID ich, @Nullable UUID besitzer, @Nullable UUID ordner) {
        return jdbc.sql("select count(*) as offen, count(*) filter (where z.unsicher) as unsicher" + WELCHE + IM_ORDNER)
                .param("ich", ich)
                .param("besitzer", besitzer)
                .param("ordner", ordner)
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
        jdbc.sql("select from dokument where id = ? for no key update")
                .param(dokument)
                .query((satz, nr) -> true)
                .optional();
        String zustand = jdbc.sql("select zustand from zuordnung where id = ? and dokument_id = ?")
                .params(einordnung, dokument)
                .query(String.class)
                .optional()
                .orElse("");
        if (zustand.equals("vorgeschlagen") || zustand.equals("automatisch")) {
            entscheide(ich, dokument, true, null);
        } else if (!jdbc.sql("select exists (select from zuordnung"
                        + " where id = ? and dokument_id = ? and zustand <> 'ersetzt')")
                .params(einordnung, dokument)
                .query(Boolean.class)
                .single()) {
            throw veraltet();
        }
    }

    /**
     * Bestätigt die jetzige Einordnung oder nimmt die Bestätigung zurück. Danach ist sie wieder ein Vorschlag mit
     * der Frist von damals. Das Dokument ist gesperrt.
     *
     * @param nimmtZurueck Eintrag im Protokoll, {@code null}, wenn jemand den Vorschlag selbst bestätigt
     */
    void entscheide(UUID ich, UUID dokument, boolean bestaetigt, @Nullable UUID nimmtZurueck) {
        record Bisher(UUID id, UUID ordner, String zustand) {}
        Bisher bisher = jdbc.sql(
                        "select id, ordner_id as ordner, zustand from zuordnung where dokument_id = ? and zustand <> 'ersetzt'")
                .param(dokument)
                .query(Bisher.class)
                .single();
        String zustand = bestaetigt ? "bestaetigt" : "vorgeschlagen";
        jdbc.sql("""
                        update zuordnung set zustand = :zustand,
                               person_id = case when :bestaetigt then cast(:ich as uuid) end,
                               entschieden_am = case when :bestaetigt then cast(:jetzt as timestamptz) end
                         where id = :id
                        """)
                .param("zustand", zustand)
                .param("bestaetigt", bestaetigt)
                .param("ich", ich)
                .param("jetzt", einordnungen.jetzt())
                .param("id", bisher.id())
                .update();
        protokoll.schreibe(new Aenderung(
                ich,
                Verlaufsarten.BESTAETIGT,
                dokument,
                bisher.id(),
                new Entscheidung(bisher.ordner(), bisher.zustand()),
                new Entscheidung(bisher.ordner(), zustand),
                nimmtZurueck));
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
                           where zustand = 'vorgeschlagen' and frist_bis <= ? returning id, dokument_id, ordner_id)
                        insert into protokoll (art, dokument_id, vorgang_id, nachher)
                        select 'einordnung_angenommen', dokument_id, id,
                               jsonb_build_object('ordner', ordner_id, 'zustand', 'automatisch')
                          from angenommen
                        """).param(einordnungen.jetzt()).update();
    }
}
