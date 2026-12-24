package io.github.damaurer.wuehlmaus.einlesen;

import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import io.github.damaurer.wuehlmaus.ablage.Eintrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.auftraege.NeuerAuftrag;
import io.github.damaurer.wuehlmaus.dokumente.Dokumentaufnahme;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Gefundene Dateien, die noch kein Dokument sind oder sich geändert haben.
 *
 * <p>Zu jedem Fund gehört genau ein Auftrag {@link Dateiaufnahme}. Beide entstehen zusammen, und der
 * Auftrag löscht den Fund zusammen mit seinem Abschluss. Deshalb geht bei einem Absturz keine Datei
 * verloren, und keine wird doppelt eingestellt.
 */
@Component
class Funde {

    /** Was der Verwalter oder jemand im Chat auslöst, soll nicht hinter tausend Dateien warten. */
    private static final int VORRANG = 2 * NeuerAuftrag.NORMALER_VORRANG;

    /** @param imEingang der eigenen Ablage, sonst im Bestand */
    record Fund(UUID id, UUID quelleId, boolean imEingang, boolean altbestand, Eintrag.Datei datei) {}

    private final JdbcClient jdbc;
    private final Auftraege auftraege;
    private final Dokumentaufnahme aufnahme;
    private final TransactionTemplate transaktion;
    private final Duration ruhe;

    Funde(
            JdbcClient jdbc,
            Auftraege auftraege,
            Dokumentaufnahme aufnahme,
            TransactionTemplate transaktion,
            @Value("${wuehlmaus.bestand.ruhe}") Duration ruhe) {
        this.jdbc = jdbc;
        this.auftraege = auftraege;
        this.aufnahme = aufnahme;
        this.transaktion = transaktion;
        this.ruhe = ruhe;
    }

    /** Merkt sich, was davon neu oder geändert ist. */
    void merke(UUID quelle, List<Eintrag.Datei> dateien) {
        transaktion.executeWithoutResult(status -> {
            boolean altbestand = !aufnahme.erfasst(quelle);
            Set<Ablagepfad> unveraendert = aufnahme.unveraenderte(quelle, dateien);
            for (Eintrag.Datei datei : dateien) {
                if (!unveraendert.contains(datei.pfad())) {
                    jdbc.sql("""
                                    insert into fund (quelle_id, pfad, groesse, geaendert_am, altbestand)
                                    values (?, ?, ?, ?, ?)
                                    on conflict (quelle_id, pfad) do nothing returning id
                                    """)
                            .params(quelle, datei.pfad().wert(), datei.groesse(), zeit(datei), altbestand)
                            .query(UUID.class)
                            .optional()
                            .ifPresent(id -> stelleEin(id, altbestand));
                }
            }
        });
    }

    Optional<Fund> finde(UUID id) {
        return jdbc.sql(
                        "select f.*, q.art = 'eingang' as im_eingang from fund f join quelle q on q.id = f.quelle_id where f.id = ?")
                .param(id)
                .query((satz, zeile) -> new Fund(
                        id,
                        satz.getObject("quelle_id", UUID.class),
                        satz.getBoolean("im_eingang"),
                        satz.getBoolean("altbestand"),
                        new Eintrag.Datei(
                                new Ablagepfad(satz.getString("pfad")),
                                satz.getLong("groesse"),
                                satz.getObject("geaendert_am", OffsetDateTime.class)
                                        .toInstant())))
                .optional();
    }

    /** Die Datei ändert sich noch. Der nächste Auftrag vergleicht mit diesem Stand. */
    void warteWeiter(Fund fund, Eintrag.Datei stand) {
        jdbc.sql("update fund set groesse = ?, geaendert_am = ? where id = ?")
                .params(stand.groesse(), zeit(stand), fund.id())
                .update();
        stelleEin(fund.id(), fund.altbestand());
    }

    void loesche(Fund fund) {
        jdbc.sql("delete from fund where id = ?").param(fund.id()).update();
    }

    private void stelleEin(UUID fund, boolean altbestand) {
        auftraege.stelleEin(NeuerAuftrag.fuer(Dateiaufnahme.NAME)
                .mitAngaben(Map.of(Dateiaufnahme.FUND, fund.toString()))
                .mitVorrang(VORRANG)
                .fuerAltbestand(altbestand)
                .fruehestensAm(Instant.now().plus(ruhe)));
    }

    private static OffsetDateTime zeit(Eintrag.Datei datei) {
        return datei.geaendertAm().atOffset(ZoneOffset.UTC);
    }
}
