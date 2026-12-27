package io.github.damaurer.wuehlmaus.einlesen;

import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import io.github.damaurer.wuehlmaus.ablage.Eintrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.auftraege.NeuerAuftrag;
import io.github.damaurer.wuehlmaus.dokumente.Dokumentaufnahme;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Quellenart;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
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

    /** @param person wem die Quelle gehört, fehlt meistens */
    record Herkunft(
            UUID id,
            Quellenart art,
            @Nullable Ablagepfad pfad,
            boolean aktiv,
            @Nullable UUID person) {

        /** Der eigenen Ablage. Sonst bleibt die Datei, wo sie ist. */
        boolean imEingang() {
            return art == Quellenart.EINGANG || art == Quellenart.EINGANGSORDNER;
        }
    }

    /** @param unveraendertSeit so lange ist sie schon gleich groß und gleich alt */
    record Fund(UUID id, Herkunft quelle, boolean altbestand, Instant unveraendertSeit, Eintrag.Datei datei) {}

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
        return jdbc.sql("""
                        select f.*, q.art, q.pfad as quellpfad, q.aktiv, q.person_id
                          from fund f join quelle q on q.id = f.quelle_id where f.id = ?
                        """)
                .param(id)
                .query((satz, zeile) -> new Fund(
                        id,
                        new Herkunft(
                                satz.getObject("quelle_id", UUID.class),
                                Quellenart.valueOf(satz.getString("art").toUpperCase(Locale.ROOT)),
                                satz.getString("quellpfad") == null
                                        ? null
                                        : new Ablagepfad(satz.getString("quellpfad")),
                                satz.getBoolean("aktiv"),
                                satz.getObject("person_id", UUID.class)),
                        satz.getBoolean("altbestand"),
                        satz.getObject("unveraendert_seit", OffsetDateTime.class)
                                .toInstant(),
                        new Eintrag.Datei(
                                new Ablagepfad(satz.getString("pfad")),
                                satz.getLong("groesse"),
                                satz.getObject("geaendert_am", OffsetDateTime.class)
                                        .toInstant())))
                .optional();
    }

    /** Die Datei ändert sich noch, oder ihr fehlt das Ende. Der nächste Auftrag vergleicht mit diesem Stand. */
    void warteWeiter(Fund fund, Eintrag.Datei stand) {
        jdbc.sql("""
                        update fund set groesse = :groesse, geaendert_am = :geaendertAm,
                               unveraendert_seit = case when groesse = :groesse and geaendert_am = :geaendertAm
                                                        then unveraendert_seit else now() end
                         where id = :id
                        """)
                .param("groesse", stand.groesse())
                .param("geaendertAm", zeit(stand))
                .param("id", fund.id())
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
