package io.github.damaurer.wuehlmaus.kontobewegungen;

import static java.util.stream.Collectors.toMap;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.fakten.Bezahlung;
import io.github.damaurer.wuehlmaus.fakten.Fristen;
import io.github.damaurer.wuehlmaus.fakten.Fristen.Fristart;
import io.github.damaurer.wuehlmaus.kontobewegungen.Exportstand.Zustand;
import io.github.damaurer.wuehlmaus.kontobewegungen.Zahlungsabgleich.Buchungsvorschlag;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.core.simple.JdbcClient.StatementSpec;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Buchungen suchen und zusammenzählen. Es rechnet die Datenbank, nie ein LLM. */
@Component
public class Kontobewegungen {

    /** Mehr zeigt die App nicht auf einmal. Die Summen zählen alle. */
    static final int HOECHSTENS = 200;

    /**
     * @param ausgaben ohne Vorzeichen
     * @param einnahmen auch, was jemand zurückgezahlt hat
     */
    public record Kontosumme(
            String waehrung, BigDecimal ausgaben, long anzahlAusgaben, BigDecimal einnahmen, long anzahlEinnahmen) {}

    /**
     * @param von so weit zurück reichen die Exporte. Fehlt, solange es keine Buchungen gibt
     * @param exporte aus denen die Buchungen stammen, der neueste zuerst
     * @param summen je Währung, die häufigste zuerst. Leer, wenn nichts passt
     * @param buchungen höchstens {@link #HOECHSTENS}, die neueste zuerst
     */
    public record Kontouebersicht(
            @Nullable LocalDate von,
            @Nullable LocalDate bis,
            List<Exportstand> exporte,
            List<Kontosumme> summen,
            long anzahl,
            List<Kontobuchung> buchungen) {}

    /**
     * @param zugeordnet damit ist sie bezahlt
     * @param vorschlaege könnten dazu passen, das muss jemand entscheiden
     */
    record Rechnungsbuchungen(List<Kontobuchung> zugeordnet, List<Kontobuchung> vorschlaege) {}

    /**
     * Manche Bank nennt bei Kartenzahlungen keinen Empfänger, und bei PayPal steht der eigentliche im Verwendungszweck.
     */
    private static final String EMPFAENGER = """
            case when b.name = '' or b.name ilike '%paypal%' then b.name || ' ' || b.zweck else b.name end
            """;

    /** Steht eine Buchung in mehreren Exporten, zählt sie einmal. */
    private static final String PASSENDE = """
            with passende as (
              select distinct on (b.vorgang) b.* from buchung b
               where b.dokument_id = any (:exporte)
                 and (cast(:von as date) is null or b.tag >= :von) and (cast(:bis as date) is null or b.tag <= :bis)
                 and (cast(:suche as text) is null
                      or strpos(lower(""" + EMPFAENGER + """
            ), lower(:suche)) > 0
                      or to_tsvector('deutsch', """ + EMPFAENGER + """
            ) @@ websearch_to_tsquery('deutsch', :suche))
               order by b.vorgang, b.name = '', b.dokument_id, b.nr)
            """;

    private final Dokumente dokumente;
    private final Zahlungsabgleich abgleich;
    private final Zahlungszuordnungen zuordnungen;
    private final Bezahlung bezahlung;
    private final Fristen fristen;
    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;

    Kontobewegungen(
            Dokumente dokumente,
            Zahlungsabgleich abgleich,
            Zahlungszuordnungen zuordnungen,
            Bezahlung bezahlung,
            Fristen fristen,
            JdbcClient jdbc,
            TransactionTemplate transaktion) {
        this.dokumente = dokumente;
        this.abgleich = abgleich;
        this.zuordnungen = zuordnungen;
        this.bezahlung = bezahlung;
        this.fristen = fristen;
        this.jdbc = jdbc;
        this.transaktion = transaktion;
    }

    /**
     * @param suche wer das Geld bekommen oder geschickt hat, {@code null} für alle
     * @param von erster Tag, {@code null} ohne Grenze
     * @param bis letzter Tag, {@code null} ohne Grenze
     */
    public Kontouebersicht uebersicht(
            UUID ich, Vorfilter vorfilter, @Nullable String suche, @Nullable LocalDate von, @Nullable LocalDate bis) {
        List<Exportstand> exporte = exporte(ich, vorfilter);
        UUID[] ids = exporte.stream().map(stand -> stand.dokument().id()).toArray(UUID[]::new);
        String wer = suche == null || suche.isBlank() ? null : suche.strip();
        List<Kontosumme> summen = frage(PASSENDE + """
                        select waehrung,
                               coalesce(-sum(betrag) filter (where betrag < 0), 0) as ausgaben,
                               count(*) filter (where betrag < 0) as anzahl_ausgaben,
                               coalesce(sum(betrag) filter (where betrag > 0), 0) as einnahmen,
                               count(*) filter (where betrag > 0) as anzahl_einnahmen
                          from passende group by waehrung order by count(*) desc, waehrung
                        """, ids, wer, von, bis)
                .query(Kontosumme.class)
                .list();
        List<Kontobuchung> buchungen = frage(
                        PASSENDE + "select * from passende order by tag desc, dokument_id, nr limit " + HOECHSTENS,
                        ids,
                        wer,
                        von,
                        bis)
                .query(Kontobuchung::lies)
                .list();
        return new Kontouebersicht(
                exporte.stream()
                        .map(Exportstand::von)
                        .filter(tag -> tag != null)
                        .min(Comparator.naturalOrder())
                        .orElse(null),
                exporte.stream()
                        .map(Exportstand::bis)
                        .filter(tag -> tag != null)
                        .max(Comparator.naturalOrder())
                        .orElse(null),
                exporte,
                summen,
                summen.stream()
                        .mapToLong(summe -> summe.anzahlAusgaben() + summe.anzahlEinnahmen())
                        .sum(),
                buchungen);
    }

    private StatementSpec frage(
            String befehl, UUID[] exporte, @Nullable String suche, @Nullable LocalDate von, @Nullable LocalDate bis) {
        return jdbc.sql(befehl)
                .param("exporte", exporte)
                .param("suche", suche)
                .param("von", von)
                .param("bis", bis);
    }

    private record Kennzahlen(
            UUID dokumentId,
            boolean wartet,
            long anzahl,
            @Nullable LocalDate von,
            @Nullable LocalDate bis) {}

    /** Alle Kontoexporte, der jüngste zuerst. */
    public List<Exportstand> exporte(UUID ich, Vorfilter vorfilter) {
        Map<UUID, Kennzahlen> zahlen = jdbc.sql("""
                        select k.dokument_id,
                               k.art = 'csv' and not exists (select from csvzuordnung z where z.kopf = k.kopf) as wartet,
                               count(b.nr) as anzahl, min(b.tag) as von, max(b.tag) as bis
                          from kontoexport k left join buchung b using (dokument_id)
                         where not k.verworfen group by k.dokument_id
                        """).query(Kennzahlen.class).list().stream()
                .collect(toMap(Kennzahlen::dokumentId, zahl -> zahl));
        return zahlen.isEmpty()
                ? List.of()
                : dokumente.finde(ich, zahlen.keySet(), vorfilter).stream()
                        .map(dokument -> stand(dokument, zahlen.get(dokument.id())))
                        .sorted(Comparator.comparing((Exportstand stand) -> stand.zustand() != Zustand.ZUORDNUNG_FEHLT)
                                .thenComparing(Exportstand::bis, Comparator.nullsLast(Comparator.reverseOrder()))
                                .thenComparing(stand -> -stand.dokument().nummer()))
                        .toList();
    }

    /**
     * Geld, das vom Konto abging.
     *
     * @param betrag ohne Vorzeichen, in Euro
     * @param name wer es bekommen hat, leer, wenn der Export es nicht sagt
     * @param export Nummer des Dokuments, in dem die Buchung steht
     * @param bekanntSeit seit wann die App sie kennt
     */
    public record Zahlungsausgang(
            LocalDate tag, BigDecimal betrag, String name, String zweck, long export, Instant bekanntSeit) {}

    /** Alle seit diesem Tag aus Exporten, die die Person sehen darf, die älteste zuerst. */
    public List<Zahlungsausgang> zahlungen(UUID ich, LocalDate seit) {
        List<UUID> exporte = jdbc.sql("select dokument_id from kontoexport where not verworfen")
                .query(UUID.class)
                .list();
        if (exporte.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                        select distinct on (b.tag, b.vorgang) b.tag, -b.betrag as betrag, b.name, b.zweck,
                               d.nummer as export, min(d.erstellt_am) over (partition by b.vorgang) as bekannt_seit
                          from buchung b join dokument d on d.id = b.dokument_id
                         where b.dokument_id = any (?) and b.betrag < 0 and b.waehrung = 'EUR' and b.tag >= ?
                         order by b.tag, b.vorgang, b.name = '', b.dokument_id, b.nr
                        """)
                .params(dokumente.sichtbare(ich, exporte).toArray(UUID[]::new), seit)
                .query((satz, nr) -> new Zahlungsausgang(
                        satz.getObject("tag", LocalDate.class),
                        satz.getBigDecimal("betrag"),
                        satz.getString("name"),
                        satz.getString("zweck"),
                        satz.getLong("export"),
                        satz.getObject("bekannt_seit", OffsetDateTime.class).toInstant()))
                .list();
    }

    /**
     * Eine Buchung in beide Richtungen.
     *
     * @param konto eigene IBAN, leer, wenn der Export sie nicht nennt
     * @param betrag Ausgaben sind negativ
     * @param name wer das Geld bekommen oder geschickt hat, leer, wenn der Export es nicht sagt
     * @param iban dessen Konto oder leer
     */
    public record Geldbewegung(
            String konto, LocalDate tag, BigDecimal betrag, String waehrung, String name, String iban, String zweck) {}

    /** Alle seit diesem Tag aus den Exporten, die zum Vorfilter gehören. Jede Buchung kommt einmal vor. */
    public List<Geldbewegung> bewegungen(UUID ich, Vorfilter vorfilter, LocalDate seit) {
        List<UUID> exporte = jdbc.sql("select dokument_id from kontoexport where not verworfen")
                .query(UUID.class)
                .list();
        if (exporte.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                        select distinct on (b.vorgang) b.konto, b.tag, b.betrag, b.waehrung, b.name, b.iban, b.zweck
                          from buchung b where b.dokument_id = any (?) and b.tag >= ?
                         order by b.vorgang, b.name = '', b.konto = '', b.dokument_id, b.nr
                        """)
                .params(dokumente.sichtbare(ich, exporte, vorfilter).toArray(UUID[]::new), seit)
                .query(Geldbewegung.class)
                .list();
    }

    Optional<Exportstand> exportstand(UUID ich, UUID dokument) {
        return exporte(ich, Vorfilter.ALLE).stream()
                .filter(stand -> stand.dokument().id().equals(dokument))
                .findFirst();
    }

    private static Exportstand stand(Dokument dokument, Kennzahlen zahlen) {
        return new Exportstand(
                dokument,
                zahlen.wartet() ? Zustand.ZUORDNUNG_FEHLT : Zustand.GELESEN,
                zahlen.anzahl(),
                zahlen.von(),
                zahlen.bis());
    }

    /** Zu allen offenen Rechnungen, die der Vorfilter zeigt. */
    List<Buchungsvorschlag> vorschlaege(UUID ich, Vorfilter vorfilter) {
        return abgleich.vorschlaege(
                ich,
                fristen.liste(ich, vorfilter, Fristart.ZAHLUNG).fristen().stream()
                        .map(frist -> frist.dokument().id())
                        .distinct()
                        .toList());
    }

    Rechnungsbuchungen zuRechnung(UUID ich, long nummer) {
        UUID rechnung = dokumente.finde(ich, nummer).id();
        List<Kontobuchung> zugeordnet =
                jdbc.sql("""
                        select distinct on (b.tag, b.vorgang) b.* from buchung b join zahlungszuordnung z using (vorgang)
                         where z.dokument_id = ? and z.passt order by b.tag, b.vorgang, b.name = '', b.dokument_id, b.nr
                        """).param(rechnung).query(Kontobuchung::lies).list();
        return new Rechnungsbuchungen(
                zugeordnet,
                zugeordnet.isEmpty()
                        ? abgleich.vorschlaege(ich, List.of(rechnung)).stream()
                                .map(Buchungsvorschlag::buchung)
                                .toList()
                        : List.of());
    }

    /** @param passt {@code false}, wenn die Buchung nichts mit der Rechnung zu tun hat */
    void entscheide(UUID ich, long nummer, UUID vorgang, boolean passt) {
        UUID rechnung = dokumente.finde(ich, nummer).id();
        // Der Zeilenschutz zeigt nur Buchungen aus Exporten, die die Person sehen darf.
        boolean ausgabe = jdbc.sql("select betrag < 0 from buchung where vorgang = ? limit 1")
                .param(vorgang)
                .query(Boolean.class)
                .optional()
                .orElseThrow(NichtGefunden::new);
        if (!ausgabe) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("konten.fehler.einnahme"));
        }
        List<String> offen = passt ? bezahlung.offen(ich, nummer) : List.of();
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            zuordnungen.setze(ich, rechnung, vorgang, passt, offen);
            return null;
        }));
    }
}
