package io.github.damaurer.wuehlmaus.aktionen;

import static java.util.stream.Collectors.toMap;
import static java.util.stream.Collectors.toUnmodifiableMap;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Der einzige Weg, auf dem der Chat etwas ändert: Die Änderung wird gespeichert und als Karte gezeigt.
 * Ausgeführt wird genau das Gespeicherte, höchstens einmal und nur, wenn die Person es bestätigt.
 */
@Component
public class Aktionen {

    /** Danach weiß kaum noch jemand, worum es ging. */
    private static final Duration GUELTIG = Duration.ofHours(1);

    /** Wer eine Karte bestätigt, schickt diesen Wert mit. So ist sicher, dass die Karte genau das zeigte. */
    private static final String PRUEFWERT = """
            encode(sha256(convert_to(jsonb_build_array(
              id, art, angaben, vorschau, dokumente, extract(epoch from gueltig_bis))::text, 'UTF8')), 'hex')
            """;

    /** Für Abfragen mit den Parametern {@code id} und {@code ich}. Eine fremde Karte sieht aus wie keine. */
    private static final String EIGENE = " id = :id and person_id = :ich and alle_sichtbar(dokumente, :ich) ";

    public enum Zustand {
        /** Wartet auf die Person. */
        OFFEN,
        AUSGEFUEHRT,
        ABGELEHNT,
        /** Niemand hat sich rechtzeitig entschieden. Steht so nicht in der Datenbank. */
        ABGELAUFEN,
        ZURUECKGENOMMEN
    }

    /**
     * @param dokumente so viele ändern sich
     * @param pruefwert gehört zum Ausführen
     */
    public record Aktionskarte(
            UUID id, Vorschau vorschau, int dokumente, Zustand zustand, Instant gueltigBis, String pruefwert) {}

    private record Gespeichert(String art, String angaben) {}

    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;
    private final JsonMapper json;
    private final Map<String, Aktionsart<?>> arten;

    Aktionen(JdbcClient jdbc, TransactionTemplate transaktion, JsonMapper json, List<Aktionsart<?>> arten) {
        this.jdbc = jdbc;
        this.transaktion = transaktion;
        this.json = json;
        this.arten = arten.stream().collect(toUnmodifiableMap(Aktionsart::name, Function.identity()));
    }

    /**
     * Bereitet eine Änderung vor. Es geschieht noch nichts.
     *
     * @param nachricht die Antwort im Chat, bei der die Karte steht
     */
    public void plane(UUID ich, UUID nachricht, Plan<?> plan) {
        jdbc.sql("""
                        insert into aktion (person_id, nachricht_id, art, angaben, vorschau, dokumente, gueltig_bis)
                        values (:ich, :nachricht, :art, :angaben::jsonb, :vorschau::jsonb, :dokumente,
                                now() + :sekunden * interval '1 second')
                        """)
                .param("ich", ich)
                .param("nachricht", nachricht)
                .param("art", plan.art().name())
                .param("angaben", json.writeValueAsString(plan.angaben()))
                .param("vorschau", json.writeValueAsString(plan.vorschau()))
                .param("dokumente", plan.dokumente().toArray(UUID[]::new))
                .param("sekunden", GUELTIG.toSeconds())
                .update();
    }

    /** Die Karten zu diesen Nachrichten, soweit die Person noch alle Dokumente darin sehen darf. */
    public Map<UUID, Aktionskarte> zu(UUID ich, Collection<UUID> nachrichten) {
        record Zeile(UUID nachricht, Aktionskarte karte) {}
        return jdbc
                .sql("""
                        select id, nachricht_id, vorschau, cardinality(dokumente) as anzahl, gueltig_bis,
                               case when zustand = 'offen' and gueltig_bis <= now() then 'abgelaufen'
                                    else zustand end as stand,
                        """ + PRUEFWERT + """
                               as pruefwert
                          from aktion
                         where nachricht_id = any (:nachrichten) and person_id = :ich
                           and alle_sichtbar(dokumente, :ich)
                        """)
                .param("nachrichten", nachrichten.toArray(UUID[]::new))
                .param("ich", ich)
                .query((satz, nr) -> new Zeile(
                        satz.getObject("nachricht_id", UUID.class),
                        new Aktionskarte(
                                satz.getObject("id", UUID.class),
                                json.readValue(satz.getString("vorschau"), Vorschau.class),
                                satz.getInt("anzahl"),
                                Zustand.valueOf(satz.getString("stand").toUpperCase(Locale.ROOT)),
                                satz.getObject("gueltig_bis", OffsetDateTime.class)
                                        .toInstant(),
                                satz.getString("pruefwert"))))
                .list()
                .stream()
                .collect(toMap(Zeile::nachricht, Zeile::karte));
    }

    /**
     * Führt aus, was die Karte zeigt.
     *
     * @param pruefwert von der Karte, die die Person vor sich hatte
     */
    public void fuehreAus(UUID ich, UUID id, @Nullable String pruefwert) {
        wechsle(ich, id, Zustand.OFFEN, Zustand.AUSGEFUEHRT, pruefwert == null ? "" : pruefwert);
    }

    public void lehneAb(UUID ich, UUID id) {
        wechsle(ich, id, Zustand.OFFEN, Zustand.ABGELEHNT, null);
    }

    /** Geht, solange sich seitdem nichts daran geändert hat. */
    public void nimmZurueck(UUID ich, UUID id) {
        wechsle(ich, id, Zustand.AUSGEFUEHRT, Zustand.ZURUECKGENOMMEN, null);
    }

    /**
     * Zustand, Änderung und Protokoll gelten zusammen oder gar nicht. Tippt jemand zweimal, wartet der zweite
     * Aufruf hier auf den ersten und findet dann den alten Zustand nicht mehr vor.
     *
     * @param pruefwert {@code null}, wenn es darauf nicht ankommt
     */
    private void wechsle(UUID ich, UUID id, Zustand von, Zustand nach, @Nullable String pruefwert) {
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            Gespeichert aktion = jdbc.sql("update aktion set zustand = :nach where" + EIGENE + """
                                    and zustand = :von and (zustand <> 'offen' or gueltig_bis > now())
                                    and (cast(:pruefwert as text) is null or :pruefwert =
                                    """ + PRUEFWERT
                            + ") returning art, angaben::text")
                    .param("nach", klein(nach))
                    .param("von", klein(von))
                    .param("id", id)
                    .param("ich", ich)
                    .param("pruefwert", pruefwert)
                    .query(Gespeichert.class)
                    .optional()
                    .orElseThrow(() -> grund(ich, id, von));
            Aktionsart<?> art = arten.get(aktion.art());
            if (art == null) {
                throw new IllegalStateException("Unbekannte Aktionsart: " + aktion.art());
            }
            if (nach != Zustand.ABGELEHNT) {
                wende(art, ich, aktion.angaben(), nach);
            }
            jdbc.sql("""
                            insert into protokoll (person_id, art, vorgang_id, nachher)
                            values (?, ?, ?, jsonb_build_object('aktion', ?::text))
                            """).params(ich, "aktion_" + klein(nach), id, aktion.art()).update();
            return null;
        }));
    }

    private <A> void wende(Aktionsart<A> art, UUID ich, String gespeichert, Zustand nach) {
        A angaben = json.readValue(gespeichert, art.angaben());
        if (nach == Zustand.AUSGEFUEHRT) {
            art.fuehreAus(ich, angaben);
        } else {
            art.nimmZurueck(ich, angaben);
        }
    }

    /** Warum sich eine Karte nicht mehr verwenden lässt. */
    private RuntimeException grund(UUID ich, UUID id, Zustand erwartet) {
        record Stand(String zustand, boolean abgelaufen) {}
        Stand stand = jdbc.sql("select zustand, gueltig_bis <= now() as abgelaufen from aktion where" + EIGENE)
                .param("id", id)
                .param("ich", ich)
                .query(Stand.class)
                .optional()
                .orElseThrow(NichtGefunden::new);
        String text;
        if (!stand.zustand().equals(klein(erwartet))) {
            text = switch (Zustand.valueOf(stand.zustand().toUpperCase(Locale.ROOT))) {
                case AUSGEFUEHRT -> "Diese Änderung ist schon ausgeführt.";
                case ABGELEHNT -> "Diese Änderung ist schon verworfen.";
                case ZURUECKGENOMMEN -> "Diese Änderung ist schon rückgängig gemacht.";
                default -> "Diese Änderung ist noch nicht ausgeführt.";
            };
        } else if (stand.abgelaufen()) {
            text = "Diese Karte ist abgelaufen. Schreib deine Nachricht noch einmal.";
        } else {
            text = "Diese Karte hat sich geändert. Lade die Seite neu und prüfe sie noch einmal.";
        }
        return new Abgelehnt(HttpStatus.CONFLICT, "Karte nicht mehr gültig", text);
    }

    private static String klein(Zustand zustand) {
        return zustand.name().toLowerCase(Locale.ROOT);
    }
}
