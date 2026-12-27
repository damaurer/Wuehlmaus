package io.github.damaurer.wuehlmaus.fakten;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Protokoll;
import io.github.damaurer.wuehlmaus.dokumente.Verlaufsart;
import io.github.damaurer.wuehlmaus.fakten.Fristen.Fristart;
import io.github.damaurer.wuehlmaus.fakten.Fristen.Merkmal;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Jemand hat erledigt, was bis zu einer Frist zu tun war. Das gilt für alle, die das Dokument sehen: Bezahlt ist eine
 * Rechnung nur einmal.
 */
@Component
class Fristerledigung implements Verlaufsart<Fristerledigung.Erledigungsstand> {

    static final String ERLEDIGT = "frist_erledigt";

    /** {@link Fristart#ZAHLUNG} */
    static final String ZAHLUNG = "zahlung";

    /**
     * @param art kleingeschrieben, siehe {@link Fristart}
     * @param gelesen siehe {@link Merkmal}
     */
    record Erledigungsstand(String art, List<String> gelesen, boolean erledigt) {

        Erledigungsstand umgekehrt() {
            return new Erledigungsstand(art, gelesen, !erledigt);
        }
    }

    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;
    private final Fristen fristen;
    private final Protokoll protokoll;

    Fristerledigung(JdbcClient jdbc, TransactionTemplate transaktion, Fristen fristen, Protokoll protokoll) {
        this.jdbc = jdbc;
        this.transaktion = transaktion;
        this.fristen = fristen;
        this.protokoll = protokoll;
    }

    /** Ist sie schon in diesem Zustand, ändert sich nichts. */
    void setze(UUID ich, long nummer, UUID angabe, boolean erledigt) {
        Merkmal merkmal = fristen.zuErledigen(ich, nummer, angabe);
        String art = merkmal.art().name().toLowerCase(Locale.ROOT);
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            sperre(merkmal.dokument());
            if (istErledigt(merkmal.dokument(), art, merkmal.gelesen()) != erledigt) {
                wechsle(ich, merkmal.dokument(), new Erledigungsstand(art, merkmal.gelesen(), erledigt), null);
            }
            return null;
        }));
    }

    /**
     * Für {@link Bezahlung}. Läuft in einer Transaktion mit {@code Zugriff.alsDienst}. Ob die Person das darf, prüft der
     * Aufrufer.
     *
     * @return ob der Stand davor noch galt. Sonst ist nichts geschehen
     */
    boolean wechsleBezahlt(UUID ich, UUID dokument, List<String> gelesen, boolean bezahlt) {
        sperre(dokument);
        if (istErledigt(dokument, ZAHLUNG, gelesen) == bezahlt) {
            return false;
        }
        Erledigungsstand neu = new Erledigungsstand(ZAHLUNG, gelesen, bezahlt);
        UUID nimmtZurueck = bezahlt ? null : protokoll.finde(dokument, ERLEDIGT, neu, neu.umgekehrt());
        wechsle(ich, dokument, neu, nimmtZurueck);
        return true;
    }

    /**
     * Für {@link Bezahlung}, wie {@link #wechsleBezahlt}, aber ohne Eintrag im Verlauf.
     *
     * @param ich {@code null}, wenn es von selbst geschieht
     */
    void vermerkeBezahlt(@Nullable UUID ich, UUID dokument, List<String> gelesen, boolean bezahlt) {
        sperre(dokument);
        speichere(ich, dokument, new Erledigungsstand(ZAHLUNG, gelesen, bezahlt));
    }

    private void wechsle(UUID ich, UUID dokument, Erledigungsstand neu, @Nullable UUID nimmtZurueck) {
        speichere(ich, dokument, neu);
        protokoll.schreibe(new Protokoll.Aenderung(ich, ERLEDIGT, dokument, null, neu.umgekehrt(), neu, nimmtZurueck));
    }

    private void speichere(@Nullable UUID ich, UUID dokument, Erledigungsstand neu) {
        String[] gelesen = neu.gelesen().toArray(String[]::new);
        if (neu.erledigt()) {
            jdbc.sql("""
                            insert into frist_erledigt (dokument_id, art, gelesen, person_id)
                            select ?, ?, g, cast(? as uuid) from unnest(cast(? as text[])) g on conflict do nothing
                            """).params(dokument, neu.art(), ich, gelesen).update();
        } else {
            jdbc.sql("delete from frist_erledigt where dokument_id = ? and art = ? and gelesen = any (?)")
                    .params(dokument, neu.art(), gelesen)
                    .update();
        }
    }

    private void sperre(UUID dokument) {
        jdbc.sql("select from dokument where id = ? for no key update")
                .param(dokument)
                .query((satz, zeile) -> true)
                .optional();
    }

    private boolean istErledigt(UUID dokument, String art, List<String> gelesen) {
        return jdbc.sql(
                        "select exists (select from frist_erledigt where dokument_id = ? and art = ? and gelesen = any (?))")
                .params(dokument, art, gelesen.toArray(String[]::new))
                .query(Boolean.class)
                .single();
    }

    @Override
    public String art() {
        return ERLEDIGT;
    }

    @Override
    public Class<Erledigungsstand> stand() {
        return Erledigungsstand.class;
    }

    @Override
    public Text text(Eintrag<Erledigungsstand> eintrag) {
        Erledigungsstand stand = eintrag.nachher();
        return stand.art().equals(ZAHLUNG)
                ? stand.erledigt() ? Text.von("verlauf.bezahlt") : Text.von("verlauf.nichtBezahlt")
                : stand.erledigt() ? Text.von("verlauf.fristErledigt") : Text.von("verlauf.fristOffen");
    }

    @Override
    public String gegenstand(Eintrag<Erledigungsstand> eintrag) {
        Erledigungsstand stand = eintrag.nachher();
        return "frist " + stand.art() + " " + String.join(" ", stand.gelesen());
    }

    @Override
    public boolean ruecknehmbar() {
        return true;
    }

    @Override
    public @Nullable Hindernis hindernis(UUID ich, Eintrag<Erledigungsstand> eintrag) {
        Erledigungsstand stand = eintrag.nachher();
        return istErledigt(eintrag.dokument(), stand.art(), stand.gelesen()) == stand.erledigt()
                ? null
                : Hindernis.inzwischenAnders();
    }

    @Override
    public void nimmZurueck(UUID ich, Eintrag<Erledigungsstand> eintrag, boolean sichtBestaetigt) {
        sperre(eintrag.dokument());
        wechsle(ich, eintrag.dokument(), eintrag.vorher(), eintrag.id());
    }
}
