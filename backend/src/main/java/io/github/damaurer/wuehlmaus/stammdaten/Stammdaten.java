package io.github.damaurer.wuehlmaus.stammdaten;

import static java.util.stream.Collectors.collectingAndThen;
import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.toList;
import static java.util.stream.Collectors.toMap;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import java.sql.Types;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Feste Angaben jeder Person. Lesen und ändern kann sie nur die Person selbst, das sichert auch der Zeilenschutz.
 *
 * <p>Ein neuer Wert ersetzt den alten nicht, er kommt dazu. Welcher heute gilt, folgt aus „gilt ab“.
 */
@Component
public class Stammdaten {

    public enum Herkunft {
        EINGABE,
        DOKUMENT
    }

    /**
     * @param gueltigAb fehlt, wenn der Wert schon immer gilt oder niemand weiß, seit wann. Aus einem Dokument meistens
     *     dessen Datum
     * @param dokument aus dem er stammt. Fehlt, wenn die Person es nicht mehr sehen darf oder es gelöscht ist
     */
    public record Stammdatum(
            UUID id,
            String wert,
            @Nullable LocalDate gueltigAb,
            @Nullable LocalDate gueltigBis,
            Herkunft herkunft,
            LocalDate eingetragenAm,
            @Nullable Dokument dokument) {}

    /**
     * Was zu einer Art gespeichert ist.
     *
     * @param aktuell gilt heute, auch wenn er schon abgelaufen ist und noch niemand einen neuen kennt
     * @param kuenftige gelten erst später, der nächste zuerst
     * @param fruehere die neuesten zuerst
     */
    public record Angabenstand(
            Stammdatenart art,
            @Nullable Stammdatum aktuell,
            boolean abgelaufen,
            List<Stammdatum> kuenftige,
            List<Stammdatum> fruehere) {}

    /** @param stand bis zu diesem Tag weiß die App, dass der Wert stimmte */
    record Eintrag(
            UUID id,
            Stammdatenart art,
            String wert,
            String vergleichswert,
            @Nullable LocalDate gueltigAb,
            @Nullable LocalDate gueltigBis,
            Herkunft herkunft,
            @Nullable UUID dokument,
            LocalDate eingetragenAm) {

        LocalDate stand() {
            return gueltigAb == null || herkunft == Herkunft.EINGABE && gueltigAb.isBefore(eingetragenAm)
                    ? eingetragenAm
                    : gueltigAb;
        }

        boolean kuenftig(LocalDate heute) {
            return gueltigAb != null && gueltigAb.isAfter(heute);
        }
    }

    /** Alle Einträge einer Art, geordnet. */
    record Reihe(@Nullable Eintrag aktuell, List<Eintrag> kuenftige, List<Eintrag> fruehere) {

        static final Reihe LEER = new Reihe(null, List.of(), List.of());

        /** @param eintraege der zuletzt eingetragene am Ende */
        static Reihe aus(List<Eintrag> eintraege, LocalDate heute) {
            List<Eintrag> geordnet = eintraege.stream()
                    .sorted(Comparator.comparing(Eintrag::gueltigAb, Comparator.nullsFirst(Comparator.naturalOrder())))
                    .toList();
            List<Eintrag> bisher = geordnet.stream()
                    .filter(eintrag -> !eintrag.kuenftig(heute))
                    .toList();
            return bisher.isEmpty()
                    ? new Reihe(null, geordnet, List.of())
                    : new Reihe(
                            bisher.getLast(),
                            geordnet.subList(bisher.size(), geordnet.size()),
                            bisher.subList(0, bisher.size() - 1).reversed());
        }
    }

    /** Was neu dazukommen soll, schon geprüft. */
    record Neu(
            UUID id,
            Stammdatenart art,
            String wert,
            @Nullable LocalDate gueltigAb,
            @Nullable LocalDate gueltigBis,
            Herkunft herkunft,
            @Nullable UUID dokument) {}

    private final JdbcClient jdbc;
    private final Dokumente dokumente;
    private final Clock uhr;

    Stammdaten(JdbcClient jdbc, Dokumente dokumente, Clock uhr) {
        this.jdbc = jdbc;
        this.dokumente = dokumente;
        this.uhr = uhr;
    }

    /** Alle Arten in fester Reihenfolge, auch solche, zu denen noch nichts gespeichert ist. */
    public List<Angabenstand> stand(UUID ich) {
        Map<Stammdatenart, Reihe> reihen = reihen(ich);
        List<UUID> ids = reihen.values().stream()
                .flatMap(reihe -> Stream.of(reihe.kuenftige(), reihe.fruehere(), liste(reihe.aktuell()))
                        .flatMap(List::stream))
                .map(Eintrag::dokument)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        Map<UUID, Dokument> sichtbar =
                dokumente.finde(ich, ids).stream().collect(toMap(Dokument::id, Function.identity()));
        LocalDate heute = LocalDate.now(uhr);
        return Arrays.stream(Stammdatenart.values())
                .map(art -> {
                    Reihe reihe = reihen.getOrDefault(art, Reihe.LEER);
                    Eintrag aktuell = reihe.aktuell();
                    return new Angabenstand(
                            art,
                            aktuell == null ? null : zeige(aktuell, sichtbar),
                            aktuell != null
                                    && aktuell.gueltigBis() != null
                                    && aktuell.gueltigBis().isBefore(heute),
                            reihe.kuenftige().stream()
                                    .map(eintrag -> zeige(eintrag, sichtbar))
                                    .toList(),
                            reihe.fruehere().stream()
                                    .map(eintrag -> zeige(eintrag, sichtbar))
                                    .toList());
                })
                .toList();
    }

    Map<Stammdatenart, Reihe> reihen(UUID ich) {
        LocalDate heute = LocalDate.now(uhr);
        return jdbc
                .sql("select * from stammdatum where person_id = ? order by eingetragen_am, id")
                .param(ich)
                .query((satz, nr) -> new Eintrag(
                        satz.getObject("id", UUID.class),
                        Stammdatenart.valueOf(satz.getString("art").toUpperCase(Locale.ROOT)),
                        satz.getString("wert"),
                        satz.getString("vergleichswert"),
                        satz.getObject("gueltig_ab", LocalDate.class),
                        satz.getObject("gueltig_bis", LocalDate.class),
                        Herkunft.valueOf(satz.getString("herkunft").toUpperCase(Locale.ROOT)),
                        satz.getObject("dokument_id", UUID.class),
                        satz.getTimestamp("eingetragen_am")
                                .toInstant()
                                .atZone(uhr.getZone())
                                .toLocalDate()))
                .list()
                .stream()
                .collect(groupingBy(
                        Eintrag::art, collectingAndThen(toList(), eintraege -> Reihe.aus(eintraege, heute))));
    }

    Reihe reihe(UUID ich, Stammdatenart art) {
        return reihen(ich).getOrDefault(art, Reihe.LEER);
    }

    /** Der bisherige Wert bleibt als früherer stehen, siehe {@link #pruefe}. */
    @Transactional
    public void trageEin(
            UUID ich,
            Stammdatenart art,
            String eingabe,
            @Nullable LocalDate gueltigAb,
            @Nullable LocalDate gueltigBis) {
        speichere(ich, pruefe(ich, art, eingabe, gueltigAb, gueltigBis));
    }

    /**
     * Prüft eine Eingabe der Person. Wirft {@link Abgelehnt}, wenn sie nicht geht oder schon so dasteht.
     *
     * @param gueltigAb ohne Angabe ab heute, wenn es davor schon einen Wert gab
     */
    Neu pruefe(
            UUID ich,
            Stammdatenart art,
            String eingabe,
            @Nullable LocalDate gueltigAb,
            @Nullable LocalDate gueltigBis) {
        String wert = art.bereinige(eingabe);
        Reihe reihe = reihe(ich, art);
        LocalDate ab = art.bleibtGleich()
                ? null
                : gueltigAb == null && reihe.aktuell() != null ? LocalDate.now(uhr) : gueltigAb;
        LocalDate bis = art.bleibtGleich() ? null : gueltigBis;
        if (ab != null && bis != null && bis.isBefore(ab)) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("stammdaten.fehler.zeitraum"));
        }
        if (reihe.aktuell() != null
                && reihe.aktuell().vergleichswert().equals(art.vergleichswert(wert))
                && reihe.aktuell().wert().equals(wert)
                && (gueltigAb == null
                        || Objects.equals(gueltigAb, reihe.aktuell().gueltigAb()))
                && Objects.equals(bis, reihe.aktuell().gueltigBis())) {
            throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("stammdaten.fehler.schonSo", "art", art.text()));
        }
        return new Neu(UUID.randomUUID(), art, wert, ab, bis, Herkunft.EINGABE, null);
    }

    void speichere(UUID ich, Neu neu) {
        jdbc.sql("""
                        insert into stammdatum (id, person_id, art, wert, vergleichswert, gueltig_ab, gueltig_bis,
                                                herkunft, dokument_id)
                        values (:id, :ich, :art, :wert, :vergleichswert, :ab, :bis, :herkunft, :dokument)
                        """)
                .param("id", neu.id())
                .param("ich", ich)
                .param("art", neu.art().gespeichert())
                .param("wert", neu.wert())
                .param("vergleichswert", neu.art().vergleichswert(neu.wert()))
                .param("ab", neu.gueltigAb(), Types.DATE)
                .param("bis", neu.gueltigBis(), Types.DATE)
                .param("herkunft", neu.herkunft().name().toLowerCase(Locale.ROOT))
                .param("dokument", neu.dokument(), Types.OTHER)
                .update();
    }

    /** Danach gilt wieder, was davor galt. */
    @Transactional
    void entferne(UUID ich, UUID id) {
        int anzahl = jdbc.sql("delete from stammdatum where id = ? and person_id = ?")
                .params(id, ich)
                .update();
        if (anzahl == 0) {
            throw new NichtGefunden();
        }
    }

    private static List<Eintrag> liste(@Nullable Eintrag eintrag) {
        return eintrag == null ? List.of() : List.of(eintrag);
    }

    private static Stammdatum zeige(Eintrag eintrag, Map<UUID, Dokument> sichtbar) {
        return new Stammdatum(
                eintrag.id(),
                eintrag.wert(),
                eintrag.gueltigAb(),
                eintrag.gueltigBis(),
                eintrag.herkunft(),
                eintrag.eingetragenAm(),
                eintrag.dokument() == null ? null : sichtbar.get(eintrag.dokument()));
    }
}
