package io.github.damaurer.wuehlmaus.fakten;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Protokoll;
import io.github.damaurer.wuehlmaus.dokumente.Verlaufsart;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * An welchem Tag ein Steuerbescheid elektronisch bereitgestellt wurde. Das steht nicht im Bescheid, nur in ELSTER und in
 * der Nachricht dazu. Deshalb sagt es eine Person.
 */
@Component
class Bereitstellung implements Verlaufsart<Bereitstellung.Stand> {

    static final String GEAENDERT = "bescheid_bereitgestellt";

    /** @param tag fehlt, wenn niemand etwas dazu gesagt hat */
    record Stand(@Nullable LocalDate tag) {}

    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;
    private final Dokumente dokumente;
    private final Faktenauskunft fakten;
    private final Protokoll protokoll;
    private final Clock uhr;

    Bereitstellung(
            JdbcClient jdbc,
            TransactionTemplate transaktion,
            Dokumente dokumente,
            Faktenauskunft fakten,
            Protokoll protokoll,
            Clock uhr) {
        this.jdbc = jdbc;
        this.transaktion = transaktion;
        this.dokumente = dokumente;
        this.fakten = fakten;
        this.protokoll = protokoll;
        this.uhr = uhr;
    }

    Map<UUID, LocalDate> zu(Collection<UUID> ids) {
        Map<UUID, LocalDate> tage = new HashMap<>();
        if (!ids.isEmpty()) {
            jdbc.sql("select dokument_id, tag from bescheid_bereitstellung where dokument_id = any (?)")
                    .param(ids.toArray(UUID[]::new))
                    .query(satz -> {
                        tage.put(satz.getObject("dokument_id", UUID.class), satz.getObject("tag", LocalDate.class));
                    });
        }
        return tage;
    }

    /**
     * Wirft {@link NichtGefunden}, wenn das Dokument kein Steuerbescheid ist.
     *
     * @param tag {@code null} vergisst die Angabe
     */
    void setze(UUID ich, long nummer, @Nullable LocalDate tag) {
        UUID dokument = dokumente.finde(ich, nummer).id();
        if (fakten.bescheiddaten(ich, List.of(dokument)).isEmpty()) {
            throw new NichtGefunden();
        }
        if (tag != null && (tag.isBefore(Einspruchsfrist.AB) || tag.isAfter(LocalDate.now(uhr)))) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("frist.einspruch.fehler.tag"));
        }
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            sperre(dokument);
            Stand bisher = stand(dokument);
            if (!Objects.equals(bisher.tag(), tag)) {
                wechsle(ich, dokument, bisher, new Stand(tag), null);
            }
            return null;
        }));
    }

    private void wechsle(UUID ich, UUID dokument, Stand bisher, Stand neu, @Nullable UUID nimmtZurueck) {
        if (neu.tag() == null) {
            jdbc.sql("delete from bescheid_bereitstellung where dokument_id = ?")
                    .param(dokument)
                    .update();
        } else {
            jdbc.sql("""
                            insert into bescheid_bereitstellung (dokument_id, tag, person_id) values (?, ?, ?)
                            on conflict (dokument_id) do update set tag = excluded.tag, person_id = excluded.person_id
                            """).params(dokument, neu.tag(), ich).update();
        }
        protokoll.schreibe(new Protokoll.Aenderung(ich, GEAENDERT, dokument, null, bisher, neu, nimmtZurueck));
    }

    private Stand stand(UUID dokument) {
        return new Stand(zu(List.of(dokument)).get(dokument));
    }

    private void sperre(UUID dokument) {
        jdbc.sql("select from dokument where id = ? for no key update")
                .param(dokument)
                .query((satz, zeile) -> true)
                .optional();
    }

    @Override
    public String art() {
        return GEAENDERT;
    }

    @Override
    public Class<Stand> stand() {
        return Stand.class;
    }

    @Override
    public Text text(Eintrag<Stand> eintrag) {
        return eintrag.nachher().tag() == null
                ? Text.von("verlauf.bereitstellungEntfernt")
                : Text.von("verlauf.bereitstellung");
    }

    @Override
    public String gegenstand(Eintrag<Stand> eintrag) {
        return "bereitstellung";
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
        wechsle(ich, eintrag.dokument(), eintrag.nachher(), eintrag.vorher(), eintrag.id());
    }
}
