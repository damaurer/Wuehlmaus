package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.aktionen.Aktionsart;
import io.github.damaurer.wuehlmaus.aktionen.Plan;
import io.github.damaurer.wuehlmaus.aktionen.Vorschau;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Papieroriginale.Originalstand;
import io.github.damaurer.wuehlmaus.dokumente.Papieroriginale.Originalzustand;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Papier, zu dem eine {@link Papierregeln Regel} sagt, wohin es gehört, und von dem noch niemand gesagt hat, dass es
 * dort liegt. Von selbst wird daraus nie eine Bestätigung. Hat eine Person bestätigt, gilt das für alle.
 */
@Component
public class Abheften implements Aktionsart<Abheften.Angaben> {

    /** Mehr zeigt und ändert die App nicht auf einmal. */
    public static final int HOECHSTENS = 200;

    /**
     * Für Abfragen mit den Parametern {@code ich}, {@code besitzer} und {@code ort}. Trifft dieselben Dokumente wie die Sicht
     * {@code original_geltung}, rechnet die Regeln aber nur einmal je Ordner aus statt für jedes Dokument.
     */
    private static final String WELCHE = """
             from dokument d join ziel on ziel.ordner_id = d.ordner_id
             join papierart p on p.dokument_id = d.id
             left join original o on o.dokument_id = d.id
            where coalesce(o.zustand = 'unbekannt', p.auf_papier)
              and (cast(:ort as uuid) is null or ziel.ort_id in (select orte_in(:ort)))
              and\s""" + Dokumente.SICHTBAR + " and " + Dokumente.GEHOERT;

    private static final String ZIEL = """
            with ziel as materialized (
              select ordner_id, ort_id, ortspfad(ort_id) as ort
                from (select id as ordner_id, papierziel(id) as ort_id from ordner offset 0) ordner
               where ort_id is not null)
            """;

    /**
     * @param anzahl so viele sind es insgesamt
     * @param dokumente höchstens {@link #HOECHSTENS}, nach dem Ort, an den sie gehören
     */
    public record Abheftliste(long anzahl, List<Dokument> dokumente) {}

    /** @param neu ob seit einem Zeitpunkt eines davon dazukam, dessen Ordner in der App feststeht */
    record Offen(long anzahl, boolean neu) {}

    /** @param ort wo das Papier liegt, nur bei {@code BESTAETIGT} */
    public record Blatt(long nummer, @Nullable UUID ort) {}

    record Papierblatt(UUID dokument, @Nullable UUID ort, Originalstand vorher) {}

    record Angaben(List<Papierblatt> blaetter, Originalzustand zustand) {}

    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;
    private final Dokumente dokumente;
    private final Papieroriginale originale;
    private final Protokoll protokoll;

    Abheften(
            JdbcClient jdbc,
            TransactionTemplate transaktion,
            Dokumente dokumente,
            Papieroriginale originale,
            Protokoll protokoll) {
        this.jdbc = jdbc;
        this.transaktion = transaktion;
        this.dokumente = dokumente;
        this.originale = originale;
        this.protokoll = protokoll;
    }

    /** @param besitzer nur Dokumente dieser Person samt den gemeinsamen, {@code null} für alle */
    public Abheftliste liste(UUID ich, @Nullable UUID besitzer) {
        return liste(ich, besitzer, null);
    }

    /** @param ort nur was dorthin oder in etwas darin gehört, {@code null} für überall */
    Abheftliste liste(UUID ich, @Nullable UUID besitzer, @Nullable UUID ort) {
        List<UUID> ids = jdbc.sql(
                        ZIEL + "select d.id" + WELCHE + " order by ziel.ort, ziel.ort_id, d.nummer limit :hoechstens")
                .param("ich", ich)
                .param("besitzer", besitzer)
                .param("ort", ort)
                .param("hoechstens", HOECHSTENS)
                .query(UUID.class)
                .list();
        Map<UUID, Dokument> gefunden =
                dokumente.finde(ich, ids).stream().collect(Collectors.toMap(Dokument::id, Function.identity()));
        long anzahl = ids.size() < HOECHSTENS
                ? ids.size()
                : offen(ich, besitzer, ort, Instant.EPOCH, Instant.EPOCH).anzahl();
        return new Abheftliste(
                anzahl,
                ids.stream().filter(gefunden::containsKey).map(gefunden::get).toList());
    }

    Offen offen(UUID ich, @Nullable UUID besitzer, Instant seit, Instant jetzt) {
        return offen(ich, besitzer, null, seit, jetzt);
    }

    /** Wie viele Dokumente, die die Person sieht, dorthin gehören, egal wessen. */
    long offenAn(UUID ich, UUID ort) {
        return offen(ich, null, ort, Instant.EPOCH, Instant.EPOCH).anzahl();
    }

    private Offen offen(UUID ich, @Nullable UUID besitzer, @Nullable UUID ort, Instant seit, Instant jetzt) {
        return jdbc.sql(ZIEL + """
                        select count(*) as anzahl, coalesce(bool_or(exists (
                          select from zuordnung z
                           where z.dokument_id = d.id and z.zustand <> 'ersetzt'
                             and coalesce(z.entschieden_am, z.frist_bis) > :seit
                             and coalesce(z.entschieden_am, z.frist_bis) <= :jetzt)), false) as neu
                        """ + WELCHE)
                .param("ich", ich)
                .param("besitzer", besitzer)
                .param("ort", ort)
                .param("seit", seit.atOffset(ZoneOffset.UTC))
                .param("jetzt", jetzt.atOffset(ZoneOffset.UTC))
                .query(Offen.class)
                .single();
    }

    /**
     * Was eine Person über mehrere Papiere sagt. Hat zu einem davon inzwischen jemand dasselbe gesagt, bleibt es
     * dabei. Hat jemand etwas anderes gesagt, wirft es {@link Abgelehnt}, und keine der Angaben gilt.
     */
    public void hefteAb(UUID ich, @Nullable List<Blatt> blaetter, @Nullable Originalzustand zustand) {
        if (blaetter == null || blaetter.isEmpty() || blaetter.size() > HOECHSTENS) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("vorschlag.fehler.anzahl", "hoechstens", HOECHSTENS));
        }
        record Gemeint(UUID dokument, Originalstand neu) {}
        // Nach Nummern, damit zwei Vorgänge nicht über Kreuz aufeinander warten.
        List<Gemeint> gemeint = blaetter.stream()
                .sorted(Comparator.comparingLong(Blatt::nummer))
                .map(blatt -> new Gemeint(
                        dokumente.finde(ich, blatt.nummer()).id(), originale.angabe(ich, zustand, blatt.ort())))
                .toList();
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            for (Gemeint eines : gemeint) {
                originale.sperre(ich, eines.dokument());
                Originalstand bisher = originale.stand(eines.dokument());
                if (istOffen(bisher)) {
                    originale.setze(ich, eines.dokument(), eines.neu(), null);
                } else if (!sagtDasselbe(bisher, eines.neu())) {
                    throw veraltet();
                }
            }
            return null;
        }));
    }

    /** @param gemeint jedes mit einem Ort, wenn der Zustand {@code BESTAETIGT} ist. Er gilt dann als bestätigt */
    public Plan<?> plane(List<Dokument> gemeint, Originalzustand zustand) {
        List<Dokument> sortiert = gemeint.stream()
                .sorted(Comparator.comparingLong(Dokument::nummer))
                .toList();
        boolean bestaetigt = zustand == Originalzustand.BESTAETIGT;
        List<Papierblatt> blaetter = Zugriff.alsDienst(() -> sortiert.stream()
                .map(dokument -> new Papierblatt(
                        dokument.id(), bestaetigt ? dokument.original().ortId() : null, originale.stand(dokument.id())))
                .toList());
        return new Plan<>(
                this,
                new Angaben(blaetter, zustand),
                new Vorschau(
                        bestaetigt
                                ? Text.von("aktion.abgeheftet", "anzahl", sortiert.size())
                                : Text.von("aktion.papierVernichtet", "anzahl", sortiert.size()),
                        sortiert.stream()
                                .map(dokument -> new Vorschau.Aenderung(
                                        Text.von("allgemein.wortlaut", "text", dokument.titel()),
                                        Papieroriginale.beschreibe(dokument.original()),
                                        bestaetigt
                                                ? Text.von(
                                                        "abheften.liegtIn",
                                                        "ort",
                                                        String.join(
                                                                " › ",
                                                                dokument.original()
                                                                        .ort()))
                                                : Text.von("original.vernichtet")))
                                .toList()),
                sortiert.stream().map(Dokument::id).collect(Collectors.toSet()));
    }

    @Override
    public String name() {
        return "papier_abheften";
    }

    @Override
    public Class<Angaben> angaben() {
        return Angaben.class;
    }

    @Override
    public void fuehreAus(UUID ich, Angaben angaben) {
        for (Papierblatt blatt : angaben.blaetter()) {
            originale.sperre(ich, blatt.dokument());
            if (!originale.stand(blatt.dokument()).equals(blatt.vorher())) {
                throw veraltet();
            }
            originale.setze(ich, blatt.dokument(), originale.angabe(ich, angaben.zustand(), blatt.ort()), null);
        }
    }

    @Override
    public void nimmZurueck(UUID ich, Angaben angaben) {
        for (Papierblatt blatt : angaben.blaetter()) {
            originale.sperre(ich, blatt.dokument());
            Originalstand jetzt = originale.stand(blatt.dokument());
            // Wer es wann bestätigt hat, steht erst seit dem Ausführen fest. Der Eintrag dazu nennt auch den Stand
            // davor.
            UUID eintrag = protokoll.finde(blatt.dokument(), Papieroriginale.GEAENDERT, blatt.vorher(), jetzt);
            if (eintrag == null || !sagtDasselbe(jetzt, originale.angabe(ich, angaben.zustand(), blatt.ort()))) {
                throw veraltet();
            }
            originale.setze(ich, blatt.dokument(), blatt.vorher(), eintrag);
        }
    }

    /** Niemand weiß, wo es liegt. */
    private static boolean istOffen(Originalstand stand) {
        return stand.zustand() == null || stand.zustand() == Originalzustand.UNBEKANNT;
    }

    private static boolean sagtDasselbe(Originalstand einer, Originalstand anderer) {
        return einer.zustand() == anderer.zustand()
                && (einer.ort() == null ? anderer.ort() == null : einer.ort().equals(anderer.ort()));
    }

    private static Abgelehnt veraltet() {
        return new Abgelehnt(HttpStatus.PRECONDITION_FAILED, Text.von("abheften.fehler.inzwischenGeaendert"));
    }
}
