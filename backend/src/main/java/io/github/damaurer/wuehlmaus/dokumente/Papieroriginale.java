package io.github.damaurer.wuehlmaus.dokumente;

import static java.util.stream.Collectors.toMap;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Protokoll.Aenderung;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Ob es ein Dokument auf Papier gibt und wo das liegt. Solange niemand etwas dazu gesagt hat, folgt es aus der
 * Datei, das steht in der Sicht {@code original_geltung}.
 */
@Component
public class Papieroriginale {

    static final String GEAENDERT = "original_geaendert";

    /** Steht kleingeschrieben in der Datenbank. */
    public enum Originalzustand {
        /** Vermutlich gibt es eines, wo, weiß niemand */
        UNBEKANNT,
        NUR_DIGITAL,
        /** Dorthin gehört es nach den {@link Papierregeln}, solange auch der Ordner in der App ein Vorschlag ist */
        VORGESCHLAGEN,
        /** Dorthin gehört es nach den {@link Papierregeln}, niemand hat es bestätigt */
        ZUGEWIESEN,
        /** Ein Mensch hat gesagt, dass es dort liegt */
        BESTAETIGT,
        ENTLIEHEN,
        VERNICHTET
    }

    /**
     * @param fragen ob es eines gibt, lässt sich aus der Datei nicht schließen, und niemand hat es bisher gesagt
     * @param ort Namen der Orte, der äußerste zuerst, leer ohne Ort. Bei Entliehenem, wohin es zurückgehört
     * @param ortEntfernt den Ort hat inzwischen jemand entfernt
     * @param bestaetigtVon Name, nur bei {@code BESTAETIGT}, ebenso {@code bestaetigtAm}
     * @param entliehenAn nur bei {@code ENTLIEHEN}, ebenso {@code entliehenSeit}
     */
    public record Papieroriginal(
            Originalzustand zustand,
            boolean fragen,
            @Nullable UUID ortId,
            List<String> ort,
            boolean ortEntfernt,
            @Nullable String bestaetigtVon,
            @Nullable Instant bestaetigtAm,
            @Nullable String entliehenAn,
            @Nullable LocalDate entliehenSeit) {

        static final Papieroriginal UNGEKLAERT =
                new Papieroriginal(Originalzustand.UNBEKANNT, false, null, List.of(), false, null, null, null, null);
    }

    /** Wie es in der Datenbank steht, für den {@link Verlauf}. Ohne {@code zustand} hat niemand etwas gesagt. */
    record Originalstand(
            @Nullable Originalzustand zustand,
            @Nullable UUID ort,
            @Nullable UUID bestaetigtVon,
            @Nullable Instant bestaetigtAm,
            @Nullable String entliehenAn,
            @Nullable LocalDate entliehenSeit) {

        static final Originalstand OFFEN = new Originalstand(null, null, null, null, null, null);
    }

    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;
    private final Orte orte;
    private final Protokoll protokoll;
    private final Clock uhr;

    Papieroriginale(JdbcClient jdbc, TransactionTemplate transaktion, Orte orte, Protokoll protokoll, Clock uhr) {
        this.jdbc = jdbc;
        this.transaktion = transaktion;
        this.orte = orte;
        this.protokoll = protokoll;
        this.uhr = uhr;
    }

    /** Welche Dokumente die Person sehen darf, prüft der Aufrufer. */
    Map<UUID, Papieroriginal> zu(Collection<UUID> dokumente) {
        return jdbc
                .sql("select * from original_geltung where dokument_id = any (?)")
                .param(dokumente.toArray(UUID[]::new))
                .query((satz, nr) -> Map.entry(satz.getObject("dokument_id", UUID.class), lies(satz, uhr.instant())))
                .list()
                .stream()
                .collect(toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    /**
     * Was die Person über das Original sagt. Nennt sie einen Ort, ist er damit bestätigt.
     *
     * @param ort nur bei {@code BESTAETIGT}
     */
    public void gibAn(UUID ich, UUID dokument, @Nullable Originalzustand zustand, @Nullable UUID ort) {
        Originalstand neu = angabe(ich, zustand, ort);
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            setze(ich, dokument, neu, null);
            return null;
        }));
    }

    /** Was in der Datenbank steht, wenn die Person das jetzt sagt. */
    Originalstand angabe(UUID ich, @Nullable Originalzustand zustand, @Nullable UUID ort) {
        return switch (zustand) {
            case BESTAETIGT -> {
                if (ort == null) {
                    throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("original.fehler.ortFehlt"));
                }
                // So genau, wie die Datenbank es speichert, sonst passte der Eintrag im Verlauf nicht dazu.
                yield new Originalstand(zustand, ort, ich, uhr.instant().truncatedTo(ChronoUnit.MICROS), null, null);
            }
            case UNBEKANNT, NUR_DIGITAL, VERNICHTET -> new Originalstand(zustand, null, null, null, null, null);
            case null, default -> throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("original.fehler.angabeFehlt"));
        };
    }

    /**
     * Läuft in einer Transaktion mit {@code Zugriff.alsDienst} und prüft, ob die Person das Dokument sieht.
     *
     * @param nimmtZurueck Eintrag im Protokoll, {@code null}, wenn jemand die Angabe gerade macht
     */
    void setze(UUID ich, UUID dokument, Originalstand neu, @Nullable UUID nimmtZurueck) {
        sperre(ich, dokument);
        if (neu.ort() != null) {
            orte.halteFest(neu.ort());
        }
        Originalstand vorher = stand(dokument);
        jdbc.sql("delete from original where dokument_id = ?").param(dokument).update();
        if (neu.zustand() != null) {
            jdbc.sql("""
                            insert into original (dokument_id, zustand, ort_id, bestaetigt_von, bestaetigt_am,
                                                  entliehen_an, entliehen_seit)
                            values (:dokument, :zustand, :ort, :von, :am, :an, :seit)
                            """)
                    .param("dokument", dokument)
                    .param("zustand", neu.zustand().name().toLowerCase(Locale.ROOT))
                    .param("ort", neu.ort(), Types.OTHER)
                    .param("von", neu.bestaetigtVon(), Types.OTHER)
                    .param(
                            "am",
                            neu.bestaetigtAm() == null
                                    ? null
                                    : neu.bestaetigtAm().atOffset(ZoneOffset.UTC),
                            Types.TIMESTAMP_WITH_TIMEZONE)
                    .param("an", neu.entliehenAn(), Types.VARCHAR)
                    .param("seit", neu.entliehenSeit(), Types.DATE)
                    .update();
        }
        protokoll.schreibe(new Aenderung(ich, GEAENDERT, dokument, null, vorher, neu, nimmtZurueck));
    }

    /** Bis zum Ende der Transaktion ändert niemand die Angabe. Wirft {@link NichtGefunden}, wenn die Person es nicht sieht. */
    void sperre(UUID ich, UUID dokument) {
        jdbc.sql("select d.id from dokument d where d.id = :dokument and " + Dokumente.SICHTBAR
                        + " for no key update of d")
                .param("dokument", dokument)
                .param("ich", ich)
                .query(UUID.class)
                .optional()
                .orElseThrow(NichtGefunden::new);
    }

    Originalstand stand(UUID dokument) {
        return jdbc.sql("select * from original where dokument_id = ?")
                .param(dokument)
                .query((satz, nr) -> new Originalstand(
                        zustand(satz),
                        satz.getObject("ort_id", UUID.class),
                        satz.getObject("bestaetigt_von", UUID.class),
                        zeitpunkt(satz, "bestaetigt_am"),
                        satz.getString("entliehen_an"),
                        satz.getObject("entliehen_seit", LocalDate.class)))
                .optional()
                .orElse(Originalstand.OFFEN);
    }

    /** Ohne Ort, oder es gibt ihn noch. */
    boolean ortVorhanden(Originalstand stand) {
        return stand.ort() == null || orte.gibtEs(stand.ort());
    }

    /** In wenigen Worten, wie auf der Karte eines Dokuments. */
    Text beschreibe(Originalstand stand) {
        if (stand.zustand() == null) {
            return Text.von("original.keineAngabe");
        }
        List<String> ort = stand.ort() == null
                ? List.of()
                : jdbc.sql("select unnest(ortspfad(?))")
                        .param(stand.ort())
                        .query(String.class)
                        .list();
        return beschreibe(stand.zustand(), ort(ort, false), stand.entliehenAn());
    }

    private static Text beschreibe(Originalzustand zustand, Object ort, @Nullable String entliehenAn) {
        return switch (zustand) {
            case UNBEKANNT -> Text.von("original.unbekannt");
            case NUR_DIGITAL -> Text.von("original.nurDigital");
            case VORGESCHLAGEN -> Text.von("original.vorgeschlagen", "ort", ort);
            case ZUGEWIESEN -> Text.von("original.zugewiesen", "ort", ort);
            case BESTAETIGT -> Text.von("original.bestaetigt", "ort", ort);
            case ENTLIEHEN -> Text.von("original.entliehen", "an", String.valueOf(entliehenAn));
            case VERNICHTET -> Text.von("original.vernichtet");
        };
    }

    static Text beschreibe(Papieroriginal original) {
        return beschreibe(original.zustand(), ort(original.ort(), original.ortEntfernt()), original.entliehenAn());
    }

    /** Ein ganzer Satz für den Chat. */
    public static Text satz(String titel, Papieroriginal original) {
        Object ort = ort(original.ort(), original.ortEntfernt());
        return switch (original.zustand()) {
            case UNBEKANNT ->
                original.fragen()
                        ? Text.von("chat.papierort.unklar", "titel", titel)
                        : Text.von("chat.papierort.unbekannt", "titel", titel);
            case NUR_DIGITAL -> Text.von("chat.papierort.nurDigital", "titel", titel);
            case VORGESCHLAGEN -> Text.von("chat.papierort.vorgeschlagen", "titel", titel, "ort", ort);
            case ZUGEWIESEN -> Text.von("chat.papierort.zugewiesen", "titel", titel, "ort", ort);
            case BESTAETIGT -> Text.von("chat.papierort.bestaetigt", "titel", titel, "ort", ort);
            case ENTLIEHEN ->
                Text.von("chat.papierort.entliehen", "titel", titel, "an", String.valueOf(original.entliehenAn()));
            case VERNICHTET -> Text.von("chat.papierort.vernichtet", "titel", titel);
        };
    }

    private static Object ort(List<String> pfad, boolean entfernt) {
        String ort = String.join(" › ", pfad);
        return entfernt ? Text.von("original.ortEntfernt", "ort", ort) : ort;
    }

    /** Ein Vorschlag mit abgelaufener Frist gilt überall schon als angenommen, siehe {@link Vorschlaege}. */
    private static Papieroriginal lies(ResultSet satz, Instant jetzt) throws SQLException {
        Instant offenBis = zeitpunkt(satz, "offen_bis");
        return new Papieroriginal(
                offenBis != null && !offenBis.isAfter(jetzt) ? Originalzustand.ZUGEWIESEN : zustand(satz),
                satz.getBoolean("fragen"),
                satz.getObject("ort_id", UUID.class),
                List.of((String[]) satz.getArray("ort").getArray()),
                satz.getBoolean("ort_entfernt"),
                satz.getString("bestaetigt_von"),
                zeitpunkt(satz, "bestaetigt_am"),
                satz.getString("entliehen_an"),
                satz.getObject("entliehen_seit", LocalDate.class));
    }

    private static Originalzustand zustand(ResultSet satz) throws SQLException {
        return Originalzustand.valueOf(satz.getString("zustand").toUpperCase(Locale.ROOT));
    }

    private static @Nullable Instant zeitpunkt(ResultSet satz, String spalte) throws SQLException {
        OffsetDateTime wert = satz.getObject(spalte, OffsetDateTime.class);
        return wert == null ? null : wert.toInstant();
    }
}
