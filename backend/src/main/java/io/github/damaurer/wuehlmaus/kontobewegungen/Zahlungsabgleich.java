package io.github.damaurer.wuehlmaus.kontobewegungen;

import static java.util.function.Function.identity;
import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.toMap;

import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.fakten.Bezahlung;
import io.github.damaurer.wuehlmaus.kontobewegungen.Zahlungspruefer.Urteil;
import io.github.damaurer.wuehlmaus.zahlungen.Erkennungszeichen;
import io.github.damaurer.wuehlmaus.zahlungen.Zahlungen;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Sucht Rechnungen zu Buchungen, immer mit den Augen einer Person: Sie muss beide Dokumente sehen dürfen. */
@Component
class Zahlungsabgleich {

    /** @param offen siehe {@link Bezahlung#offen} */
    record Treffer(UUID rechnung, UUID vorgang, List<String> offen) {}

    /** Diese Buchung könnte diese Rechnung bezahlt haben. */
    record Buchungsvorschlag(Dokument rechnung, Kontobuchung buchung) {}

    /** @param text alles, worin die Rechnungsnummer stehen könnte */
    private record Paar(UUID rechnung, Kontobuchung buchung, String text) {}

    private record Bewertet(Dokument rechnung, Erkennungszeichen zeichen, Kontobuchung buchung, Urteil urteil) {}

    /** Ausgaben und Dokumente, die denselben Betrag nennen und über die noch niemand entschieden hat. */
    private static final String PAARE = """
            with ausgabe as (
              select distinct on (b.vorgang) b.* from buchung b
               where b.betrag < 0 and b.waehrung = 'EUR'
                 and (cast(:vorgaenge as uuid[]) is null or b.vorgang = any (:vorgaenge))
                 and not exists (select from zahlungszuordnung z where z.vorgang = b.vorgang and z.passt)
               order by b.vorgang, b.iban = '', b.dokument_id, b.nr),
            nennt as (
              select dokument_id, vergleichswert as betrag from fakt
               where art = 'betrag' and (cast(:rechnungen as uuid[]) is null or dokument_id = any (:rechnungen))
              union
              select dokument_id, vergleichswert from faktpruefung
               where art = 'betrag' and (cast(:rechnungen as uuid[]) is null or dokument_id = any (:rechnungen))
              union
              select dokument_id, betrag::text from zahlungsangabe
               where cast(:rechnungen as uuid[]) is null or dokument_id = any (:rechnungen))
            select n.dokument_id as rechnung, a.* from ausgabe a join nennt n on n.betrag = (-a.betrag)::text
             where not exists (select from kontoexport k where k.dokument_id = n.dokument_id and not k.verworfen)
               and not exists (
                 select from zahlungszuordnung z where z.vorgang = a.vorgang and z.dokument_id = n.dokument_id)
             order by a.tag, a.vorgang
            """;

    private final JdbcClient jdbc;
    private final Dokumente dokumente;
    private final Zahlungen zahlungen;
    private final Bezahlung bezahlung;

    Zahlungsabgleich(JdbcClient jdbc, Dokumente dokumente, Zahlungen zahlungen, Bezahlung bezahlung) {
        this.jdbc = jdbc;
        this.dokumente = dokumente;
        this.zahlungen = zahlungen;
        this.bezahlung = bezahlung;
    }

    /**
     * Was ohne Nachfrage feststeht.
     *
     * @param dokument der Export oder die Rechnung, um die es geht, {@code null} für alles
     */
    List<Treffer> sichere(UUID ich, @Nullable UUID dokument) {
        // Auch wenn es nur um eine Rechnung geht: Eine zweite könnte genauso gut passen.
        List<UUID> vorgaenge = dokument == null
                ? null
                : Stream.concat(
                                imExport(dokument).stream(),
                                paare(null, List.of(dokument)).stream()
                                        .map(paar -> paar.buchung().vorgang()))
                        .distinct()
                        .toList();
        List<Paar> paare = vorgaenge != null && vorgaenge.isEmpty() ? List.of() : paare(vorgaenge, null);
        Map<UUID, List<Bewertet>> jeVorgang = bewerte(ich, paare).stream()
                .filter(bewertet -> bewertet.urteil() == Urteil.SICHER)
                .collect(groupingBy(bewertet -> bewertet.buchung().vorgang()));
        List<Treffer> treffer = new ArrayList<>();
        jeVorgang.values().stream()
                .filter(Zahlungsabgleich::dieselbeForderung)
                .flatMap(List::stream)
                .sorted(Comparator.comparing(bewertet -> bewertet.buchung().tag()))
                .forEach(bewertet -> treffer.add(new Treffer(
                        bewertet.rechnung().id(),
                        bewertet.buchung().vorgang(),
                        // Ist sie zweimal bezahlt, hat sie schon die erste Buchung abgehakt.
                        treffer.stream()
                                        .anyMatch(anderer -> anderer.rechnung()
                                                .equals(bewertet.rechnung().id()))
                                ? List.of()
                                : bezahlung.offen(ich, bewertet.rechnung().nummer()))));
        return treffer;
    }

    /** Was jemand entscheiden sollte, je Rechnung die früheste Buchung zuerst. */
    List<Buchungsvorschlag> vorschlaege(UUID ich, Collection<UUID> rechnungen) {
        return rechnungen.isEmpty()
                ? List.of()
                : bewerte(ich, paare(null, rechnungen)).stream()
                        .filter(bewertet -> bewertet.urteil() != Urteil.NEIN)
                        .map(bewertet -> new Buchungsvorschlag(bewertet.rechnung(), bewertet.buchung()))
                        .toList();
    }

    /** Rechnung und Mahnung meinen dasselbe Geld. Sonst wäre unklar, welche von beiden bezahlt ist. */
    private static boolean dieselbeForderung(List<Bewertet> sichere) {
        return sichere.stream()
                        .map(bewertet -> Objects.requireNonNull(Zahlungspruefer.rechnungsnummer(bewertet.zeichen()))
                                .replaceAll("[^\\p{L}\\d]", "")
                                .toLowerCase(java.util.Locale.ROOT))
                        .distinct()
                        .count()
                == 1;
    }

    private List<Bewertet> bewerte(UUID ich, List<Paar> paare) {
        Map<UUID, Dokument> rechnungen =
                dokumente
                        .finde(
                                ich,
                                paare.stream().map(Paar::rechnung).distinct().toList())
                        .stream()
                        .collect(toMap(Dokument::id, identity()));
        Map<UUID, Erkennungszeichen> zeichen = new HashMap<>();
        List<Bewertet> ergebnis = new ArrayList<>();
        for (Paar paar : paare) {
            Dokument rechnung = rechnungen.get(paar.rechnung());
            if (rechnung != null) {
                Erkennungszeichen daran = zeichen.computeIfAbsent(
                        rechnung.id(), id -> zahlungen.erkennungszeichen(ich, rechnung.nummer()));
                ergebnis.add(new Bewertet(
                        rechnung, daran, paar.buchung(), Zahlungspruefer.pruefe(daran, paar.buchung(), paar.text())));
            }
        }
        return ergebnis;
    }

    private List<UUID> imExport(UUID dokument) {
        return jdbc.sql("select vorgang from buchung where dokument_id = ?")
                .param(dokument)
                .query(UUID.class)
                .list();
    }

    private List<Paar> paare(@Nullable Collection<UUID> vorgaenge, @Nullable Collection<UUID> rechnungen) {
        return jdbc.sql(PAARE)
                .param("vorgaenge", feld(vorgaenge))
                .param("rechnungen", feld(rechnungen))
                .query((satz, nr) -> new Paar(
                        satz.getObject("rechnung", UUID.class),
                        Kontobuchung.lies(satz, nr),
                        satz.getString("zweck") + " " + satz.getString("referenz")))
                .list();
    }

    private static UUID @Nullable [] feld(@Nullable Collection<UUID> ids) {
        return ids == null ? null : ids.toArray(UUID[]::new);
    }
}
