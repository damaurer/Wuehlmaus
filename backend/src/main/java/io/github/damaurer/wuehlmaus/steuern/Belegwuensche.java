package io.github.damaurer.wuehlmaus.steuern;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Protokoll;
import io.github.damaurer.wuehlmaus.dokumente.Verlaufsart;
import io.github.damaurer.wuehlmaus.steuern.Belegwuensche.Belegstand;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Locale;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Die Tabelle {@code steuerbeleg}. Darin steht je Dokument, was jemand zu diesem Beleg gesagt hat. */
@Component
class Belegwuensche implements Verlaufsart<Belegstand> {

    static final String GEAENDERT = "steuerbeleg_geaendert";

    enum Wunsch {
        /** Die App entscheidet */
        OFFEN,
        AUFNEHMEN,
        AUSSCHLIESSEN
    }

    /**
     * Steht so auch im Protokoll.
     *
     * @param thema fehlt, wenn das der App gilt, ebenso {@code jahr} und {@code betrag}
     * @param ohneNachfolger im Jahr darauf fehlt keiner
     */
    record Belegstand(
            Wunsch wunsch,
            @Nullable Steuerthema thema,
            @Nullable Integer jahr,
            @Nullable BigDecimal betrag,
            boolean ohneNachfolger) {

        static final Belegstand LEER = new Belegstand(Wunsch.OFFEN, null, null, null, false);

        /** Eigene Angaben gibt es nur zu Belegen, die jemand aufgenommen hat. */
        Belegstand mit(
                Wunsch wunsch, @Nullable Steuerthema thema, @Nullable Integer jahr, @Nullable BigDecimal betrag) {
            return wunsch == Wunsch.AUFNEHMEN
                    ? new Belegstand(wunsch, thema, jahr, betrag, ohneNachfolger)
                    : new Belegstand(wunsch, null, null, null, ohneNachfolger);
        }

        Belegstand mitNachfolger(boolean ohne) {
            return new Belegstand(wunsch, thema, jahr, betrag, ohne);
        }
    }

    /** Für Abfragen, die {@code steuerbeleg w} mit {@code left join} dazunehmen. */
    static final String SPALTEN = "w.wunsch, w.thema, w.jahr as wunschjahr, w.betrag, w.ohne_nachfolger";

    private final JdbcClient jdbc;
    private final Protokoll protokoll;

    Belegwuensche(JdbcClient jdbc, Protokoll protokoll) {
        this.jdbc = jdbc;
        this.protokoll = protokoll;
    }

    static Belegstand lies(ResultSet satz) throws SQLException {
        String wunsch = satz.getString("wunsch");
        return new Belegstand(
                wunsch == null ? Wunsch.OFFEN : Wunsch.valueOf(wunsch.toUpperCase(Locale.ROOT)),
                Steuerthema.aus(satz.getString("thema")),
                satz.getObject("wunschjahr", Integer.class),
                satz.getBigDecimal("betrag"),
                satz.getBoolean("ohne_nachfolger"));
    }

    Belegstand stand(UUID dokument) {
        return jdbc.sql("select " + SPALTEN + " from steuerbeleg w where w.dokument_id = ?")
                .param(dokument)
                .query((satz, nr) -> lies(satz))
                .optional()
                .orElse(Belegstand.LEER);
    }

    /** Läuft mit {@code Zugriff.alsDienst}. Ob die Person das Dokument sehen darf, ist geprüft. */
    @Transactional(propagation = Propagation.MANDATORY)
    void aendere(UUID ich, UUID dokument, UnaryOperator<Belegstand> aenderung) {
        sperre(dokument);
        wechsle(ich, dokument, aenderung, null);
    }

    /** Wie {@link #aendere}, im Verlauf steht es aber als Rücknahme des Wechsels von {@code alt} zu {@code neu}. */
    @Transactional(propagation = Propagation.MANDATORY)
    void nimmZurueck(UUID ich, UUID dokument, Belegstand alt, Belegstand neu, UnaryOperator<Belegstand> aenderung) {
        sperre(dokument);
        wechsle(ich, dokument, aenderung, protokoll.finde(dokument, GEAENDERT, alt, neu));
    }

    private void wechsle(UUID ich, UUID dokument, UnaryOperator<Belegstand> aenderung, @Nullable UUID nimmtZurueck) {
        Belegstand bisher = stand(dokument);
        Belegstand neu = aenderung.apply(bisher);
        if (!neu.equals(bisher)) {
            speichere(dokument, neu);
            protokoll.schreibe(new Protokoll.Aenderung(ich, GEAENDERT, dokument, null, bisher, neu, nimmtZurueck));
        }
    }

    private void speichere(UUID dokument, Belegstand stand) {
        if (stand.equals(Belegstand.LEER)) {
            jdbc.sql("delete from steuerbeleg where dokument_id = ?")
                    .param(dokument)
                    .update();
            return;
        }
        jdbc.sql("""
                        insert into steuerbeleg (dokument_id, wunsch, thema, jahr, betrag, ohne_nachfolger)
                        values (?, ?, ?, cast(? as smallint), cast(? as numeric), ?)
                        on conflict (dokument_id) do update
                          set wunsch = excluded.wunsch, thema = excluded.thema, jahr = excluded.jahr,
                              betrag = excluded.betrag, ohne_nachfolger = excluded.ohne_nachfolger, geaendert_am = now()
                        """)
                .params(
                        dokument,
                        stand.wunsch() == Wunsch.OFFEN
                                ? null
                                : stand.wunsch().name().toLowerCase(Locale.ROOT),
                        stand.thema() == null ? null : stand.thema().gespeichert(),
                        stand.jahr(),
                        stand.betrag(),
                        stand.ohneNachfolger())
                .update();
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
    public Class<Belegstand> stand() {
        return Belegstand.class;
    }

    @Override
    public Text text(Eintrag<Belegstand> eintrag) {
        Belegstand vorher = eintrag.vorher() == null ? Belegstand.LEER : eintrag.vorher();
        Belegstand nachher = eintrag.nachher();
        if (vorher.ohneNachfolger() != nachher.ohneNachfolger()) {
            return nachher.ohneNachfolger()
                    ? Text.von("verlauf.steuerbelegOhneNachfolger")
                    : Text.von("verlauf.steuerbelegMitNachfolger");
        }
        if (vorher.wunsch() == nachher.wunsch()) {
            return Text.von("verlauf.steuerbelegAngaben");
        }
        return switch (nachher.wunsch()) {
            case AUFNEHMEN -> Text.von("verlauf.steuerbelegAufgenommen");
            case AUSSCHLIESSEN -> Text.von("verlauf.steuerbelegAusgeschlossen");
            case OFFEN -> Text.von("verlauf.steuerbelegOffen");
        };
    }

    @Override
    public String gegenstand(Eintrag<Belegstand> eintrag) {
        return "steuerbeleg";
    }

    @Override
    public boolean ruecknehmbar() {
        return true;
    }

    @Override
    public @Nullable Hindernis hindernis(UUID ich, Eintrag<Belegstand> eintrag) {
        return stand(eintrag.dokument()).equals(eintrag.nachher()) ? null : Hindernis.inzwischenAnders();
    }

    @Override
    public void nimmZurueck(UUID ich, Eintrag<Belegstand> eintrag, boolean sichtBestaetigt) {
        sperre(eintrag.dokument());
        Belegstand vorher = eintrag.vorher() == null ? Belegstand.LEER : eintrag.vorher();
        speichere(eintrag.dokument(), vorher);
        protokoll.schreibe(new Protokoll.Aenderung(
                ich, GEAENDERT, eintrag.dokument(), null, eintrag.nachher(), vorher, eintrag.id()));
    }
}
