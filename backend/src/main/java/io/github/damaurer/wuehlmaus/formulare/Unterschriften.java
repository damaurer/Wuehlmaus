package io.github.damaurer.wuehlmaus.formulare;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.texte.Unterschriftsbild;
import io.github.damaurer.wuehlmaus.zugaenge.Geheimnis;
import io.github.damaurer.wuehlmaus.zugaenge.Zugaenge;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Die hinterlegten Unterschriften, verschlüsselt wie Zugangsdaten. Jede Person bekommt nur ihre eigene, siehe
 * docs/entwicklung.md, Abschnitt "Unterschrift".
 */
@Component
public class Unterschriften {

    public enum Unterschriftslage {
        KEINE,
        /** Der Hauptschlüssel fehlt oder ist ein anderer als damals */
        UNLESBAR,
        BEREIT
    }

    /** @param seit fehlt, solange es keine gibt */
    public record Unterschriftsstand(
            Unterschriftslage lage, @Nullable Instant seit) {}

    /**
     * @param nummer des Dokuments. Fehlt samt Titel, wenn die Person es nicht mehr sieht
     * @param text was geschah
     */
    record Verwendung(
            Instant am,
            Text text,
            @Nullable Long nummer,
            @Nullable String titel) {}

    private record Zeile(UUID zugang, Instant seit) {}

    private static final int VERWENDUNGEN_HOECHSTENS = 50;

    private final JdbcClient jdbc;
    private final Zugaenge zugaenge;
    private final TransactionTemplate transaktion;

    Unterschriften(JdbcClient jdbc, Zugaenge zugaenge, TransactionTemplate transaktion) {
        this.jdbc = jdbc;
        this.zugaenge = zugaenge;
        this.transaktion = transaktion;
    }

    public Unterschriftsstand stand(UUID ich) {
        return finde(ich)
                .map(zeile -> new Unterschriftsstand(
                        zugaenge.lesbar(zeile.zugang()) ? Unterschriftslage.BEREIT : Unterschriftslage.UNLESBAR,
                        zeile.seit()))
                .orElseGet(() -> new Unterschriftsstand(Unterschriftslage.KEINE, null));
    }

    /** Ein PNG mit durchsichtigem Grund. */
    public byte[] bild(UUID ich) {
        UUID zugang = finde(ich).orElseThrow(NichtGefunden::new).zugang();
        try {
            return Base64.getDecoder()
                    .decode(Zugriff.alsDienst(() -> zugaenge.lies(zugang)).klartext());
        } catch (IllegalStateException e) {
            throw new Abgelehnt(HttpStatus.SERVICE_UNAVAILABLE, Text.von("unterschrift.unlesbar"));
        }
    }

    /** Ersetzt die bisherige. Was damit schon unterschrieben ist, bleibt, wie es ist. */
    void hinterlege(UUID ich, byte[] png) {
        String bild = Base64.getEncoder()
                .encodeToString(Unterschriftsbild.bereite(png)
                        .orElseThrow(() ->
                                new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("unterschrift.fehler.unbrauchbar"))));
        try {
            Zugriff.alsDienst(() -> transaktion.execute(status -> {
                Optional<Zeile> bisher = gesperrte(ich);
                if (bisher.isPresent()) {
                    zugaenge.ersetze(bisher.get().zugang(), new Geheimnis(bild));
                    jdbc.sql("update unterschrift set hinterlegt_am = now() where person_id = ?")
                            .param(ich)
                            .update();
                } else {
                    jdbc.sql("insert into unterschrift (person_id, zugang_id) values (?, ?)")
                            .params(ich, zugaenge.speichere(new Geheimnis(bild)))
                            .update();
                }
                protokolliere(ich, "unterschrift_hinterlegt");
                return null;
            }));
        } catch (IllegalStateException e) {
            throw new Abgelehnt(HttpStatus.SERVICE_UNAVAILABLE, Text.von("unterschrift.fehler.schluesselFehlt"));
        }
    }

    /** Danach fehlt sie auch in allen Formularen, die noch nicht abgelegt sind. */
    void loesche(UUID ich) {
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            gesperrte(ich).ifPresent(zeile -> {
                jdbc.sql("delete from unterschrift where person_id = ?")
                        .param(ich)
                        .update();
                zugaenge.loesche(zeile.zugang());
                protokolliere(ich, "unterschrift_entfernt");
            });
            return null;
        }));
    }

    /** Die letzten zuerst. Läuft mit {@code Zugriff.alsPerson}. */
    List<Verwendung> verwendungen(UUID ich) {
        return jdbc.sql("""
                        select p.zeit, p.nachher ->> 'zweck' as zweck, d.nummer, d.titel
                          from protokoll p left join dokument d on d.id = p.dokument_id
                         where p.person_id = ? and p.art = ? order by p.id desc limit ?
                        """)
                .params(ich, Unterschriftsverwendung.ART, VERWENDUNGEN_HOECHSTENS)
                .query((satz, zeile) -> new Verwendung(
                        satz.getObject("zeit", OffsetDateTime.class).toInstant(),
                        Unterschriftsverwendung.Zweck.valueOf(satz.getString("zweck"))
                                .text(),
                        satz.getObject("nummer", Long.class),
                        satz.getString("titel")))
                .list();
    }

    private Optional<Zeile> finde(UUID ich) {
        return finde(ich, "");
    }

    /** Zwei gleichzeitige Änderungen derselben Person warten aufeinander. */
    private Optional<Zeile> gesperrte(UUID ich) {
        jdbc.sql("select from person where id = ? for no key update")
                .param(ich)
                .query((satz, zeile) -> true)
                .optional();
        return finde(ich, " for update");
    }

    private Optional<Zeile> finde(UUID ich, String sperre) {
        return jdbc.sql("select zugang_id, hinterlegt_am from unterschrift where person_id = ?" + sperre)
                .param(ich)
                .query((satz, zeile) -> new Zeile(
                        satz.getObject("zugang_id", UUID.class),
                        satz.getObject("hinterlegt_am", OffsetDateTime.class).toInstant()))
                .optional();
    }

    private void protokolliere(UUID ich, String art) {
        jdbc.sql("insert into protokoll (person_id, art) values (?, ?)")
                .params(ich, art)
                .update();
    }
}
