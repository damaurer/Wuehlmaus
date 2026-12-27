package io.github.damaurer.wuehlmaus.kaeufe;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Protokoll;
import io.github.damaurer.wuehlmaus.dokumente.Verlaufsart;
import io.github.damaurer.wuehlmaus.kaeufe.Kaufwuensche.Kaufstand;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Locale;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Die Tabelle {@code kauf}. Darin steht je Beleg, was jemand zu diesem Kauf gesagt hat. */
@Component
class Kaufwuensche implements Verlaufsart<Kaufstand> {

    static final String GEAENDERT = "kauf_geaendert";

    enum Wunsch {
        /** Die App entscheidet */
        OFFEN,
        AUFNEHMEN,
        AUSSCHLIESSEN
    }

    /**
     * Steht so auch im Protokoll.
     *
     * @param name fehlt, wenn gilt, was in den Dokumenten steht, ebenso {@code gekauftAm} und {@code garantieBis}
     */
    record Kaufstand(
            Wunsch wunsch,
            @Nullable String name,
            @Nullable LocalDate gekauftAm,
            @Nullable LocalDate garantieBis) {

        static final Kaufstand LEER = new Kaufstand(Wunsch.OFFEN, null, null, null);

        /** Eigene Angaben gibt es nur zu Käufen, die jemand aufgenommen hat. */
        static Kaufstand von(
                Wunsch wunsch, @Nullable String name, @Nullable LocalDate gekauftAm, @Nullable LocalDate garantieBis) {
            return wunsch == Wunsch.AUFNEHMEN
                    ? new Kaufstand(wunsch, name, gekauftAm, garantieBis)
                    : new Kaufstand(wunsch, null, null, null);
        }
    }

    /** Für Abfragen, die {@code kauf w} mit {@code left join} dazunehmen. */
    static final String SPALTEN = "w.wunsch, w.name as wunschname, w.gekauft_am, w.garantie_bis";

    private final JdbcClient jdbc;
    private final Protokoll protokoll;

    Kaufwuensche(JdbcClient jdbc, Protokoll protokoll) {
        this.jdbc = jdbc;
        this.protokoll = protokoll;
    }

    static Kaufstand lies(ResultSet satz) throws SQLException {
        String wunsch = satz.getString("wunsch");
        return wunsch == null
                ? Kaufstand.LEER
                : new Kaufstand(
                        Wunsch.valueOf(wunsch.toUpperCase(Locale.ROOT)),
                        satz.getString("wunschname"),
                        satz.getObject("gekauft_am", LocalDate.class),
                        satz.getObject("garantie_bis", LocalDate.class));
    }

    Kaufstand stand(UUID beleg) {
        return jdbc.sql("select " + SPALTEN + " from kauf w where w.dokument_id = ?")
                .param(beleg)
                .query((satz, nr) -> lies(satz))
                .optional()
                .orElse(Kaufstand.LEER);
    }

    /** Läuft mit {@code Zugriff.alsDienst}. Ob die Person den Beleg sehen darf, ist geprüft. */
    @Transactional(propagation = Propagation.MANDATORY)
    void aendere(UUID ich, UUID beleg, UnaryOperator<Kaufstand> aenderung) {
        sperre(beleg);
        wechsle(ich, beleg, aenderung, null);
    }

    /** Wie {@link #aendere}, im Verlauf steht es aber als Rücknahme des Wechsels von {@code alt} zu {@code neu}. */
    @Transactional(propagation = Propagation.MANDATORY)
    void nimmZurueck(UUID ich, UUID beleg, Kaufstand alt, Kaufstand neu, UnaryOperator<Kaufstand> aenderung) {
        sperre(beleg);
        wechsle(ich, beleg, aenderung, protokoll.finde(beleg, GEAENDERT, alt, neu));
    }

    private void wechsle(UUID ich, UUID beleg, UnaryOperator<Kaufstand> aenderung, @Nullable UUID nimmtZurueck) {
        Kaufstand bisher = stand(beleg);
        Kaufstand neu = aenderung.apply(bisher);
        if (!neu.equals(bisher)) {
            speichere(beleg, neu);
            protokoll.schreibe(new Protokoll.Aenderung(ich, GEAENDERT, beleg, null, bisher, neu, nimmtZurueck));
        }
    }

    private void speichere(UUID beleg, Kaufstand stand) {
        if (stand.wunsch() == Wunsch.OFFEN) {
            jdbc.sql("delete from kauf where dokument_id = ?").param(beleg).update();
            return;
        }
        jdbc.sql("""
                        insert into kauf (dokument_id, wunsch, name, gekauft_am, garantie_bis)
                        values (?, ?, ?, cast(? as date), cast(? as date))
                        on conflict (dokument_id) do update
                          set wunsch = excluded.wunsch, name = excluded.name, gekauft_am = excluded.gekauft_am,
                              garantie_bis = excluded.garantie_bis, geaendert_am = now()
                        """)
                .params(
                        beleg,
                        stand.wunsch().name().toLowerCase(Locale.ROOT),
                        stand.name(),
                        stand.gekauftAm(),
                        stand.garantieBis())
                .update();
    }

    private void sperre(UUID beleg) {
        jdbc.sql("select from dokument where id = ? for no key update")
                .param(beleg)
                .query((satz, zeile) -> true)
                .optional();
    }

    @Override
    public String art() {
        return GEAENDERT;
    }

    @Override
    public Class<Kaufstand> stand() {
        return Kaufstand.class;
    }

    @Override
    public Text text(Eintrag<Kaufstand> eintrag) {
        Kaufstand vorher = eintrag.vorher() == null ? Kaufstand.LEER : eintrag.vorher();
        Kaufstand nachher = eintrag.nachher();
        if (vorher.wunsch() == nachher.wunsch()) {
            return Text.von("verlauf.kaufAngaben");
        }
        return switch (nachher.wunsch()) {
            case AUFNEHMEN -> Text.von("verlauf.kaufAufgenommen");
            case AUSSCHLIESSEN -> Text.von("verlauf.kaufAusgeschlossen");
            case OFFEN -> Text.von("verlauf.kaufOffen");
        };
    }

    @Override
    public String gegenstand(Eintrag<Kaufstand> eintrag) {
        return "kauf";
    }

    @Override
    public boolean ruecknehmbar() {
        return true;
    }

    @Override
    public @Nullable Hindernis hindernis(UUID ich, Eintrag<Kaufstand> eintrag) {
        return stand(eintrag.dokument()).equals(eintrag.nachher()) ? null : Hindernis.inzwischenAnders();
    }

    @Override
    public void nimmZurueck(UUID ich, Eintrag<Kaufstand> eintrag, boolean sichtBestaetigt) {
        sperre(eintrag.dokument());
        Kaufstand vorher = eintrag.vorher() == null ? Kaufstand.LEER : eintrag.vorher();
        speichere(eintrag.dokument(), vorher);
        protokoll.schreibe(new Protokoll.Aenderung(
                ich, GEAENDERT, eintrag.dokument(), null, eintrag.nachher(), vorher, eintrag.id()));
    }
}
