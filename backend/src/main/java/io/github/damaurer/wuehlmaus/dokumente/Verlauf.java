package io.github.damaurer.wuehlmaus.dokumente;

import static java.util.stream.Collectors.toUnmodifiableMap;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Verlaufsart.Eintrag;
import io.github.damaurer.wuehlmaus.dokumente.Verlaufsart.Hindernis;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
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
 * Was mit den Dokumenten geschehen ist, und der Weg zurück. Es zählt nur, was die Person jetzt sehen darf, auch
 * bei ihren eigenen Änderungen.
 */
@Component
public class Verlauf {

    static final int JE_SEITE = 50;

    public enum Ruecknahme {
        MOEGLICH,
        /** Gerade nicht, aber vielleicht gleich */
        LAEUFT,
        /** Etwas spricht dagegen, siehe {@link Verlaufseintrag#grund} */
        GEHT_NICHT,
        /** Ist schon zurückgenommen */
        ERLEDIGT,
        /**
         * Dafür gibt es keinen Weg zurück. So ist es bei der Einordnung durch die Wühlmaus und bei einem
         * Zurücknehmen, auf das noch etwas gefolgt ist
         */
        NIE
    }

    /**
     * @param art die der {@link Verlaufsart}
     * @param nummer die des Dokuments
     * @param titel so heißt das Dokument jetzt
     * @param person Name, fehlt, wenn es von selbst geschah
     * @param grund nur bei {@link Ruecknahme#GEHT_NICHT} und {@link Ruecknahme#LAEUFT}
     */
    public record Verlaufseintrag(
            UUID id,
            Instant am,
            String art,
            long nummer,
            String titel,
            @Nullable String person,
            Text text,
            Ruecknahme ruecknahme,
            @Nullable Text grund) {}

    /** @param weitere es gibt ältere, sie beginnen nach {@code letzter} */
    public record Verlaufsseite(
            List<Verlaufseintrag> eintraege,
            boolean weitere,
            @Nullable UUID letzter) {}

    private record Zeile(
            UUID id,
            UUID dokument,
            String art,
            @Nullable UUID person,
            @Nullable UUID vorgang,
            @Nullable String vorher,
            @Nullable String nachher,
            @Nullable UUID nimmtZurueck) {}

    private record Fund(
            Zeile zeile,
            Instant am,
            long nummer,
            String titel,
            @Nullable String name) {}

    private record Lage(Ruecknahme ruecknahme, @Nullable Text grund) {}

    /** @param neuester der letzte überhaupt, er lässt sich immer als Nächstes zurücknehmen */
    private record Kette(@Nullable UUID neuester, List<UUID> wirksam) {}

    private static final String SPALTEN =
            "select p.id, p.dokument_id, p.art, p.person_id, p.vorgang_id, p.vorher, p.nachher, p.nimmt_zurueck";

    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;
    private final JsonMapper json;
    private final Dokumente dokumente;
    private final Map<String, Verlaufsart<?>> arten;

    Verlauf(
            JdbcClient jdbc,
            TransactionTemplate transaktion,
            JsonMapper json,
            Dokumente dokumente,
            List<Verlaufsart<?>> arten) {
        this.jdbc = jdbc;
        this.transaktion = transaktion;
        this.json = json;
        this.dokumente = dokumente;
        this.arten = arten.stream().collect(toUnmodifiableMap(Verlaufsart::art, Function.identity()));
    }

    /**
     * Das Neueste zuerst.
     *
     * @param besitzer nur Dokumente dieser Person samt den gemeinsamen, {@code null} für alle
     * @param nummer nur dieses Dokument, {@code null} für alle. Wirft {@link NichtGefunden}, wenn die Person es
     *     nicht sehen darf
     * @param nurPersonen ohne das, was die Wühlmaus von selbst getan hat
     * @param vor nur was älter ist als dieser Eintrag, {@code null} für den Anfang
     */
    public Verlaufsseite liste(
            UUID ich, @Nullable UUID besitzer, @Nullable Long nummer, boolean nurPersonen, @Nullable UUID vor) {
        UUID dokument = nummer == null ? null : dokumente.finde(ich, nummer).id();
        List<Fund> funde = jdbc.sql(SPALTEN + """
                        , p.zeit, d.nummer, d.titel, q.name
                          from protokoll p join dokument d on d.id = p.dokument_id left join person q on q.id = p.person_id
                         where (cast(:dokument as uuid) is null or p.dokument_id = :dokument)
                           and (cast(:vor as uuid) is null or p.id < :vor)
                           and (not :nurPersonen or p.person_id is not null)
                           and p.art = any (:arten) and
                        """ + Dokumente.SICHTBAR + " and " + Dokumente.GEHOERT
                        + " order by p.id desc limit :anzahl")
                .param("ich", ich)
                .param("besitzer", besitzer)
                .param("dokument", dokument)
                .param("vor", vor)
                .param("nurPersonen", nurPersonen)
                .param("arten", arten.keySet().toArray(String[]::new))
                .param("anzahl", JE_SEITE + 1)
                .query((satz, nr) -> new Fund(
                        lies(satz, nr),
                        satz.getObject("zeit", OffsetDateTime.class).toInstant(),
                        satz.getLong("nummer"),
                        satz.getString("titel"),
                        satz.getString("name")))
                .list();
        List<Fund> seite = funde.subList(0, Math.min(funde.size(), JE_SEITE));
        Map<String, Kette> ketten = ketten(
                seite.stream().map(fund -> fund.zeile().dokument()).distinct().toList());
        List<Verlaufseintrag> eintraege = new ArrayList<>();
        for (Fund fund : seite) {
            Text text = text(fund.zeile());
            if (text != null) {
                Lage lage = lage(ich, fund.zeile(), ketten);
                eintraege.add(new Verlaufseintrag(
                        fund.zeile().id(),
                        fund.am(),
                        fund.zeile().art(),
                        fund.nummer(),
                        fund.titel(),
                        fund.name(),
                        text,
                        lage.ruecknahme(),
                        lage.grund()));
            }
        }
        return new Verlaufsseite(
                eintraege,
                funde.size() > JE_SEITE,
                seite.isEmpty() ? null : seite.getLast().zeile().id());
    }

    /**
     * Macht rückgängig, was dieser Eintrag festhält. Auch das steht danach im Verlauf und lässt sich zurücknehmen.
     *
     * <p>Mit 412 lehnt sie ab, wenn inzwischen etwas dagegen spricht. Die Antwort 409 fragt nach, wenn danach
     * andere das Dokument sehen als vorher.
     */
    public void nimmZurueck(UUID ich, long nummer, UUID eintrag, boolean sichtBestaetigt) {
        UUID dokument = dokumente.finde(ich, nummer).id();
        Zeile zeile = jdbc.sql(SPALTEN + " from protokoll p where p.id = ? and p.dokument_id = ?")
                .params(eintrag, dokument)
                .query(this::lies)
                .optional()
                .filter(gefunden -> arten.containsKey(gefunden.art()) && text(gefunden) != null)
                .orElseThrow(NichtGefunden::new);
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            jdbc.sql("select from dokument where id = ? for no key update")
                    .param(dokument)
                    .query((satz, nr) -> true)
                    .optional();
            Lage lage = lage(ich, zeile, ketten(List.of(dokument)));
            if (lage.ruecknahme() != Ruecknahme.MOEGLICH) {
                Text grund = switch (lage.ruecknahme()) {
                    case ERLEDIGT -> Text.von("verlauf.grund.erledigt");
                    case NIE -> Text.von("verlauf.grund.nie");
                    default -> lage.grund();
                };
                throw new Abgelehnt(HttpStatus.PRECONDITION_FAILED, grund);
            }
            nimmZurueck(art(zeile), ich, zeile, sichtBestaetigt);
            return null;
        }));
    }

    private <S> void nimmZurueck(Verlaufsart<S> art, UUID ich, Zeile zeile, boolean sichtBestaetigt) {
        art.nimmZurueck(ich, eintrag(art, zeile), sichtBestaetigt);
    }

    /** Wer etwas zurücknimmt, liest, was er zurückgenommen hat. */
    private @Nullable Text text(Zeile zeile) {
        if (zeile.nimmtZurueck() == null) {
            return text(art(zeile), zeile);
        }
        Text was = text(
                art(zeile),
                new Zeile(
                        zeile.id(),
                        zeile.dokument(),
                        zeile.art(),
                        zeile.person(),
                        zeile.vorgang(),
                        zeile.nachher(),
                        zeile.vorher(),
                        null));
        return was == null ? null : Text.von("verlauf.zurueckgenommen", "was", was);
    }

    private <S> @Nullable Text text(Verlaufsart<S> art, Zeile zeile) {
        return art.text(eintrag(art, zeile));
    }

    private Lage lage(UUID ich, Zeile zeile, Map<String, Kette> ketten) {
        Verlaufsart<?> art = art(zeile);
        String gegenstand = gegenstand(art, zeile);
        if (!art.ruecknehmbar() || gegenstand == null) {
            return new Lage(Ruecknahme.NIE, null);
        }
        Kette kette = ketten.get(gegenstand);
        boolean wirksam = kette.wirksam().contains(zeile.id());
        boolean letzter = zeile.id().equals(kette.neuester())
                || wirksam && zeile.id().equals(kette.wirksam().getLast());
        if (!letzter && wirksam) {
            return new Lage(Ruecknahme.GEHT_NICHT, Text.von("verlauf.grund.neuere"));
        }
        if (!letzter) {
            return new Lage(zeile.nimmtZurueck() == null ? Ruecknahme.ERLEDIGT : Ruecknahme.NIE, null);
        }
        Hindernis hindernis = hindernis(art, ich, zeile);
        if (hindernis == null) {
            return new Lage(Ruecknahme.MOEGLICH, null);
        }
        return new Lage(hindernis.voruebergehend() ? Ruecknahme.LAEUFT : Ruecknahme.GEHT_NICHT, hindernis.grund());
    }

    private <S> @Nullable Hindernis hindernis(Verlaufsart<S> art, UUID ich, Zeile zeile) {
        return art.hindernis(ich, eintrag(art, zeile));
    }

    /**
     * Je Gegenstand, welche Einträge jetzt noch gelten, der älteste zuerst. Ein Eintrag, der etwas zurücknimmt,
     * stellt wieder her, was vor dem zurückgenommenen galt.
     */
    private Map<String, Kette> ketten(Collection<UUID> betroffen) {
        Map<String, Kette> ketten = new HashMap<>();
        Map<UUID, List<UUID>> davor = new HashMap<>();
        jdbc.sql(
                        SPALTEN
                                + " from protokoll p where p.dokument_id = any (:dokumente) and p.art = any (:arten) order by p.id")
                .param("dokumente", betroffen.toArray(UUID[]::new))
                .param("arten", arten.keySet().toArray(String[]::new))
                .query(this::lies)
                .list()
                .forEach(zeile -> {
                    String gegenstand = gegenstand(art(zeile), zeile);
                    if (gegenstand == null) {
                        return;
                    }
                    Kette bisher = ketten.getOrDefault(gegenstand, new Kette(null, List.of()));
                    davor.put(zeile.id(), bisher.wirksam());
                    List<UUID> wirksam = zeile.nimmtZurueck() == null ? null : davor.get(zeile.nimmtZurueck());
                    if (wirksam == null) {
                        wirksam = new ArrayList<>(bisher.wirksam());
                        wirksam.add(zeile.id());
                    }
                    ketten.put(gegenstand, new Kette(zeile.id(), wirksam));
                });
        return ketten;
    }

    private <S> @Nullable String gegenstand(Verlaufsart<S> art, Zeile zeile) {
        String gegenstand = art.gegenstand(eintrag(art, zeile));
        return gegenstand == null ? null : zeile.dokument() + " " + gegenstand;
    }

    private Verlaufsart<?> art(Zeile zeile) {
        return arten.get(zeile.art());
    }

    private <S> Eintrag<S> eintrag(Verlaufsart<S> art, Zeile zeile) {
        return new Eintrag<>(
                zeile.id(),
                zeile.dokument(),
                zeile.person(),
                zeile.vorgang(),
                zeile.vorher() == null ? null : json.readValue(zeile.vorher(), art.stand()),
                json.readValue(zeile.nachher() == null ? "{}" : zeile.nachher(), art.stand()));
    }

    private Zeile lies(ResultSet satz, int nr) throws SQLException {
        return new Zeile(
                satz.getObject("id", UUID.class),
                satz.getObject("dokument_id", UUID.class),
                satz.getString("art"),
                satz.getObject("person_id", UUID.class),
                satz.getObject("vorgang_id", UUID.class),
                satz.getString("vorher"),
                satz.getString("nachher"),
                satz.getObject("nimmt_zurueck", UUID.class));
    }
}
