package io.github.damaurer.wuehlmaus.zahlungen;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Protokoll;
import io.github.damaurer.wuehlmaus.dokumente.Verlaufsart;
import io.github.damaurer.wuehlmaus.zahlungen.Zahlung.Zahlungspruefung;
import io.github.damaurer.wuehlmaus.zahlungen.Zahlungsangaben.Stand;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Die Tabelle {@code zahlungsangabe}. Darin steht, was jemand mit der Rechnung verglichen hat. */
@Component
class Zahlungsangaben implements Verlaufsart<Stand> {

    static final String BESTAETIGT = "zahlung_bestaetigt";

    /** @param daten fehlt, solange niemand etwas bestätigt hat */
    record Stand(@Nullable Zahlungsdaten daten) {}

    record Bestaetigt(Zahlungsdaten daten, Zahlungspruefung wer) {}

    private final JdbcClient jdbc;
    private final Protokoll protokoll;
    private final Clock uhr;

    Zahlungsangaben(JdbcClient jdbc, Protokoll protokoll, Clock uhr) {
        this.jdbc = jdbc;
        this.protokoll = protokoll;
        this.uhr = uhr;
    }

    Optional<Bestaetigt> zu(UUID dokument) {
        return jdbc.sql("""
                        select z.*, p.name from zahlungsangabe z left join person p on p.id = z.person_id
                         where z.dokument_id = ?
                        """)
                .param(dokument)
                .query((satz, nr) -> new Bestaetigt(
                        new Zahlungsdaten(
                                satz.getString("empfaenger"),
                                satz.getString("iban"),
                                satz.getBigDecimal("betrag").toPlainString(),
                                satz.getString("zweck")),
                        new Zahlungspruefung(
                                satz.getString("name"),
                                satz.getObject("bestaetigt_am", OffsetDateTime.class)
                                        .atZoneSameInstant(uhr.getZone())
                                        .toLocalDate())))
                .optional();
    }

    /** Läuft mit {@code Zugriff.alsDienst}. Ob die Person das Dokument sehen darf, ist geprüft. */
    @Transactional(propagation = Propagation.MANDATORY)
    void setze(UUID ich, UUID dokument, Zahlungsdaten daten) {
        sperre(dokument);
        Stand neu = new Stand(daten);
        if (!neu.equals(stand(dokument))) {
            wechsle(ich, dokument, neu, null);
        }
    }

    private Stand stand(UUID dokument) {
        return new Stand(zu(dokument).map(Bestaetigt::daten).orElse(null));
    }

    private void wechsle(UUID ich, UUID dokument, Stand neu, @Nullable UUID nimmtZurueck) {
        Stand bisher = stand(dokument);
        Zahlungsdaten daten = neu.daten();
        if (daten == null) {
            jdbc.sql("delete from zahlungsangabe where dokument_id = ?")
                    .param(dokument)
                    .update();
        } else {
            jdbc.sql("""
                            insert into zahlungsangabe (dokument_id, empfaenger, iban, betrag, zweck, person_id)
                            values (?, ?, ?, ?, ?, ?)
                            on conflict (dokument_id) do update
                              set empfaenger = excluded.empfaenger, iban = excluded.iban, betrag = excluded.betrag,
                                  zweck = excluded.zweck, person_id = excluded.person_id, bestaetigt_am = now()
                            """)
                    .params(
                            dokument,
                            daten.empfaenger(),
                            daten.iban(),
                            new BigDecimal(daten.betrag()),
                            daten.zweck(),
                            ich)
                    .update();
        }
        protokoll.schreibe(new Protokoll.Aenderung(ich, BESTAETIGT, dokument, null, bisher, neu, nimmtZurueck));
    }

    private void sperre(UUID dokument) {
        jdbc.sql("select from dokument where id = ? for no key update")
                .param(dokument)
                .query((satz, zeile) -> true)
                .optional();
    }

    @Override
    public String art() {
        return BESTAETIGT;
    }

    @Override
    public Class<Stand> stand() {
        return Stand.class;
    }

    @Override
    public Text text(Eintrag<Stand> eintrag) {
        return eintrag.nachher().daten() == null
                ? Text.von("verlauf.zahlungVerworfen")
                : Text.von("verlauf.zahlungBestaetigt");
    }

    @Override
    public String gegenstand(Eintrag<Stand> eintrag) {
        return "zahlung";
    }

    @Override
    public boolean ruecknehmbar() {
        return true;
    }

    @Override
    public @Nullable Hindernis hindernis(UUID ich, Eintrag<Stand> eintrag) {
        return stand(eintrag.dokument()).equals(eintrag.nachher()) ? null : Hindernis.inzwischenAnders();
    }

    @Override
    public void nimmZurueck(UUID ich, Eintrag<Stand> eintrag, boolean sichtBestaetigt) {
        sperre(eintrag.dokument());
        wechsle(ich, eintrag.dokument(), eintrag.vorher() == null ? new Stand(null) : eintrag.vorher(), eintrag.id());
    }
}
