package io.github.damaurer.wuehlmaus.kontobewegungen;

import io.github.damaurer.wuehlmaus.kontobewegungen.Vorgangszuordnung.Bekannt;
import io.github.damaurer.wuehlmaus.texte.Kontoexport;
import io.github.damaurer.wuehlmaus.texte.Kontoexport.Art;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Schreibt die Tabelle {@code buchung}. */
@Component
class Buchungen {

    private static final int SCHUB = 1_000;

    private final JdbcClient jdbc;
    private final JdbcTemplate schuebe;
    private final Spaltenwahlen wahlen;

    Buchungen(JdbcClient jdbc, JdbcTemplate schuebe, Spaltenwahlen wahlen) {
        this.jdbc = jdbc;
        this.schuebe = schuebe;
        this.wahlen = wahlen;
    }

    /** @return leer auch dann, wenn noch niemand gesagt hat, welche Spalte was bedeutet */
    List<Umsatz> umsaetze(Kontoexport export) {
        return export.art() == Art.CAMT
                ? export.zeilen().stream().map(Umsatz::ausCamt).toList()
                : wahlen.zu(export.kopf())
                        .map(wahl -> Tabellenleser.lies(export, wahl).umsaetze())
                        .orElse(List.of());
    }

    boolean gibtEsZu(UUID dokument) {
        return jdbc.sql("select exists (select from buchung where dokument_id = ?)")
                .param(dokument)
                .query(Boolean.class)
                .single();
    }

    /**
     * Ersetzt die Buchungen eines Dokuments. Kennt sie die App schon, auch aus demselben Dokument, behalten sie ihren
     * Vorgang und damit ihre Rechnung. Läuft mit {@code Zugriff.alsDienst}.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    void ersetze(UUID dokument, String kopf, List<Umsatz> umsaetze) {
        // Zwei Exporte zugleich fänden sich gegenseitig nicht.
        jdbc.sql("select pg_advisory_xact_lock(hashtext('buchung'))")
                .query((satz, nr) -> true)
                .single();
        boolean gibtEsNoch = jdbc.sql("select id from dokument where id = ? for key share")
                .param(dokument)
                .query(UUID.class)
                .optional()
                .isPresent();
        if (!gibtEsNoch) {
            return;
        }
        List<UUID> vorgaenge = umsaetze.isEmpty()
                ? List.of()
                : Vorgangszuordnung.ordne(umsaetze, kopf, bekannte(umsaetze), UUID::randomUUID);
        jdbc.sql("delete from buchung where dokument_id = ?").param(dokument).update();
        List<Object[]> zeilen = new ArrayList<>();
        IntStream.range(0, umsaetze.size()).forEach(i -> {
            Umsatz u = umsaetze.get(i);
            zeilen.add(new Object[] {
                dokument,
                i + 1,
                vorgaenge.get(i),
                u.konto(),
                u.tag(),
                u.betrag(),
                u.waehrung(),
                u.name(),
                u.iban(),
                u.zweck(),
                u.referenz()
            });
        });
        schuebe.batchUpdate("""
                insert into buchung
                  (dokument_id, nr, vorgang, konto, tag, betrag, waehrung, name, iban, zweck, referenz)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, zeilen, SCHUB, (befehl, zeile) -> {
            for (int i = 0; i < zeile.length; i++) {
                befehl.setObject(i + 1, zeile[i]);
            }
        });
    }

    private List<Bekannt> bekannte(List<Umsatz> umsaetze) {
        LocalDate von =
                umsaetze.stream().map(Umsatz::tag).min(LocalDate::compareTo).orElseThrow();
        LocalDate bis =
                umsaetze.stream().map(Umsatz::tag).max(LocalDate::compareTo).orElseThrow();
        return jdbc.sql("""
                        select b.*, coalesce(k.kopf, '') as kopf
                          from buchung b left join kontoexport k using (dokument_id)
                         where b.tag between ? and ? order by b.dokument_id, b.nr
                        """)
                .params(von, bis)
                .query((satz, nr) ->
                        new Bekannt(satz.getObject("vorgang", UUID.class), satz.getString("kopf"), umsatz(satz)))
                .list();
    }

    static Umsatz umsatz(ResultSet satz) throws SQLException {
        return new Umsatz(
                satz.getString("konto"),
                satz.getObject("tag", LocalDate.class),
                satz.getBigDecimal("betrag"),
                satz.getString("waehrung"),
                satz.getString("name"),
                satz.getString("iban"),
                satz.getString("zweck"),
                satz.getString("referenz"));
    }
}
