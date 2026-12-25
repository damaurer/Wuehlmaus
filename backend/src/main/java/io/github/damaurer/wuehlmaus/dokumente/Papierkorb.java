package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Protokoll.Aenderung;
import io.github.damaurer.wuehlmaus.dokumente.Verlaufsarten.Nichts;
import java.sql.Array;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Gelöschte Dokumente. 30 Tage lang lassen sie sich zurückholen, so lange sieht sie niemand außerhalb des Papierkorbs.
 * Danach, oder wenn es jemand ausdrücklich will, entfernt sie die {@link Dokumententfernung}.
 *
 * <p>Löschen und zurückholen darf, wem ein Dokument gehört, bei gemeinsamen jeder, der sie sieht. Das regelt die
 * Funktion {@code darf_loeschen} in der Datenbank.
 */
@Component
public class Papierkorb {

    /** Steht auch in V50__papierkorb.sql. */
    static final Duration FRIST = Duration.ofDays(30);

    /**
     * @param notiz ob es eine Notiz ist
     * @param geloeschtVon Name der Person
     * @param entferntAm dann verschwindet es für immer
     * @param bleibt Dateien außerhalb der eigenen Ablage. Sie bleiben auch danach liegen
     */
    public record Geloeschtes(
            long nummer,
            String titel,
            boolean notiz,
            Instant geloeschtAm,
            String geloeschtVon,
            Instant entferntAm,
            List<String> bleibt) {}

    private record Stand(boolean notiz, boolean erlaubt) {}

    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;
    private final Dokumente dokumente;
    private final Protokoll protokoll;
    private final Archivierung archivierung;
    private final Auftraege auftraege;

    Papierkorb(
            JdbcClient jdbc,
            TransactionTemplate transaktion,
            Dokumente dokumente,
            Protokoll protokoll,
            Archivierung archivierung,
            Auftraege auftraege) {
        this.jdbc = jdbc;
        this.transaktion = transaktion;
        this.dokumente = dokumente;
        this.protokoll = protokoll;
        this.archivierung = archivierung;
        this.auftraege = auftraege;
    }

    /** Das zuletzt Gelöschte zuerst. */
    List<Geloeschtes> liste(UUID ich) {
        return Zugriff.alsDienst(() -> jdbc.sql("""
                        select d.nummer, d.titel, d.geloescht_am, p.name,
                               exists (select from notiz n where n.dokument_id = d.id) as notiz,
                               array(select f.pfad from datei f
                                      where f.dokument_id = d.id and f.ablage_id is null and f.vermisst_seit is null
                                      order by f.pfad) as bleibt
                          from papierkorb k join dokument d on d.id = k.dokument_id
                          join person p on p.id = d.geloescht_von
                         where k.person_id = ? order by d.geloescht_am desc, d.id
                        """)
                .param(ich)
                .query((satz, zeile) -> {
                    Instant am =
                            satz.getObject("geloescht_am", OffsetDateTime.class).toInstant();
                    Array bleibt = satz.getArray("bleibt");
                    return new Geloeschtes(
                            satz.getLong("nummer"),
                            satz.getString("titel"),
                            satz.getBoolean("notiz"),
                            am,
                            satz.getString("name"),
                            am.plus(FRIST),
                            List.of((String[]) bleibt.getArray()));
                })
                .list());
    }

    void loesche(UUID ich, long nummer) {
        UUID dokument = dokumente.finde(ich, nummer).id();
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            loesche(ich, dokument);
            return null;
        }));
    }

    void stelleWiederHer(UUID ich, long nummer) {
        UUID dokument = findeGeloeschtes(ich, nummer);
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            stelleWiederHer(ich, dokument);
            return null;
        }));
    }

    /** Lässt sich nicht zurücknehmen. Aus dem Papierkorb verschwindet es sofort, der Rest kurz danach. */
    void entferne(UUID ich, long nummer) {
        UUID dokument = findeGeloeschtes(ich, nummer);
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            sperreGeloeschtes(ich, dokument);
            jdbc.sql("update dokument set endgueltig = true where id = ?")
                    .param(dokument)
                    .update();
            auftraege.stelleEin(Dokumententfernung.auftrag(dokument));
            return null;
        }));
    }

    // Ab hier läuft alles in einer Transaktion mit Zugriff.alsDienst und prüft die Rechte selbst.

    @Transactional(propagation = Propagation.MANDATORY)
    void loesche(UUID ich, UUID dokument) {
        Stand stand = jdbc.sql("""
                        select exists (select from notiz n where n.dokument_id = d.id) as notiz,
                               darf_loeschen(d.id, :ich) as erlaubt
                          from dokument d where d.id = :dokument and
                        """ + Dokumente.SICHTBAR + " for no key update of d")
                .param("ich", ich)
                .param("dokument", dokument)
                .query(Stand.class)
                .optional()
                .orElseThrow(NichtGefunden::new);
        if (!stand.erlaubt()) {
            throw fremdes(stand.notiz());
        }
        protokolliere(ich, stand.notiz() ? Verlaufsarten.NOTIZ_GELOESCHT : Verlaufsarten.GELOESCHT, dokument);
        jdbc.sql("update dokument set geloescht_am = now(), geloescht_von = ? where id = ?")
                .params(ich, dokument)
                .update();
        // Aus dem offenen Archiv muss die Datei gleich weg, dort sähe sie sonst noch jeder.
        archivierung.veranlasse(dokument);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    void stelleWiederHer(UUID ich, UUID dokument) {
        sperreGeloeschtes(ich, dokument);
        jdbc.sql("update dokument set geloescht_am = null, geloescht_von = null where id = ?")
                .param(dokument)
                .update();
        // Weitere Orte derselben Datei, die inzwischen aufgetaucht sind, findet die nächste Durchsicht wieder.
        jdbc.sql("""
                        delete from geloeschte_datei g using datei f
                         where f.dokument_id = ? and f.quelle_id = g.quelle_id and f.sha256 = g.sha256
                        """).param(dokument).update();
        boolean notiz = jdbc.sql("select exists (select from notiz where dokument_id = ?)")
                .param(dokument)
                .query(Boolean.class)
                .single();
        protokolliere(ich, notiz ? Verlaufsarten.NOTIZ_WIEDERHERGESTELLT : Verlaufsarten.WIEDERHERGESTELLT, dokument);
        archivierung.veranlasse(dokument);
    }

    /** Wirft {@link Abgelehnt}, wenn die Person es zwar sieht, aber nicht löschen darf. */
    void verlangeRecht(UUID ich, Dokumente.Dokument dokument) {
        if (!dokumente.darfLoeschen(ich, dokument.id())) {
            throw fremdes(dokument.notiz() != null);
        }
    }

    private UUID findeGeloeschtes(UUID ich, long nummer) {
        return Zugriff.alsDienst(() ->
                        jdbc.sql("""
                                select d.id from papierkorb k join dokument d on d.id = k.dokument_id
                                 where d.nummer = ? and k.person_id = ?
                                """).params(nummer, ich).query(UUID.class).optional())
                .orElseThrow(() -> {
                    dokumente.finde(ich, nummer);
                    return nichtGeloescht();
                });
    }

    private void sperreGeloeschtes(UUID ich, UUID dokument) {
        // Erst sperren, dann nachsehen: Vielleicht hat es gerade jemand zurückgeholt oder endgültig gelöscht.
        jdbc.sql("select id from dokument where id = ? for no key update")
                .param(dokument)
                .query(UUID.class)
                .optional();
        if (!jdbc.sql("select exists (select from papierkorb where dokument_id = ? and person_id = ?)")
                .params(dokument, ich)
                .query(Boolean.class)
                .single()) {
            throw nichtGeloescht();
        }
    }

    private void protokolliere(UUID ich, String art, UUID dokument) {
        protokoll.schreibe(new Aenderung(ich, art, dokument, null, null, new Nichts(), null));
    }

    private static Abgelehnt fremdes(boolean notiz) {
        return new Abgelehnt(
                HttpStatus.CONFLICT, notiz ? Text.von("notiz.fehler.fremde") : Text.von("papierkorb.fehler.fremdes"));
    }

    private static Abgelehnt nichtGeloescht() {
        return new Abgelehnt(HttpStatus.CONFLICT, Text.von("papierkorb.fehler.nichtDarin"));
    }
}
