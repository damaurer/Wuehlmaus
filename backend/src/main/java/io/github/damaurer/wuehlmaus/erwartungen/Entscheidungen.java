package io.github.damaurer.wuehlmaus.erwartungen;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Protokoll;
import io.github.damaurer.wuehlmaus.dokumente.Verlaufsart;
import io.github.damaurer.wuehlmaus.erwartungen.Entscheidungen.Erwartungsstand;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Die Tabelle {@code erwartung}. Darin steht, was jemand zu einer Reihe gesagt hat. Sie hängt an einem ihrer Dokumente und
 * ist deshalb nur für die da, die es sehen.
 */
@Component
class Entscheidungen implements Verlaufsart<Erwartungsstand> {

    static final String GEAENDERT = "erwartung_geaendert";

    enum Wunsch {
        /** Niemand hat etwas gesagt */
        OFFEN,
        ERINNERN,
        /** Kommt nicht mehr, oder es soll niemand daran erinnert werden */
        AUS
    }

    /**
     * Steht so auch im Protokoll.
     *
     * @param rhythmus fehlt nur bei {@link Wunsch#OFFEN}
     * @param entfallen an diesen Tagen etwa kam nichts, und das ist in Ordnung
     */
    record Erwartungsstand(Wunsch wunsch, @Nullable Rhythmus rhythmus, List<LocalDate> entfallen) {

        static final Erwartungsstand LEER = new Erwartungsstand(Wunsch.OFFEN, null, List.of());
    }

    record Entscheidung(Erwartungsstand stand, Instant am) {}

    private final JdbcClient jdbc;
    private final Protokoll protokoll;

    Entscheidungen(JdbcClient jdbc, Protokoll protokoll) {
        this.jdbc = jdbc;
        this.protokoll = protokoll;
    }

    /** Für Abfragen, die {@code erwartung w} mit {@code left join} dazunehmen. */
    static @Nullable Entscheidung lies(ResultSet satz) throws SQLException {
        String wunsch = satz.getString("wunsch");
        return wunsch == null
                ? null
                : new Entscheidung(
                        new Erwartungsstand(
                                Wunsch.valueOf(wunsch.toUpperCase(Locale.ROOT)),
                                Rhythmus.aus(satz.getString("rhythmus")),
                                Arrays.stream((java.sql.Date[])
                                                satz.getArray("entfallen").getArray())
                                        .map(java.sql.Date::toLocalDate)
                                        .toList()),
                        satz.getObject("geaendert_am", OffsetDateTime.class).toInstant());
    }

    private Erwartungsstand stand(UUID dokument) {
        return jdbc.sql("select w.* from erwartung w where w.dokument_id = ?")
                .param(dokument)
                .query((satz, nr) -> lies(satz))
                .optional()
                .map(Entscheidung::stand)
                .orElse(Erwartungsstand.LEER);
    }

    /** Läuft mit {@code Zugriff.alsDienst}. Ob die Person das Dokument sehen darf, ist geprüft. */
    @Transactional(propagation = Propagation.MANDATORY)
    void aendere(UUID ich, UUID dokument, UnaryOperator<Erwartungsstand> aenderung) {
        sperre(dokument);
        Erwartungsstand bisher = stand(dokument);
        Erwartungsstand neu = aenderung.apply(bisher);
        if (!neu.equals(bisher)) {
            speichere(dokument, neu);
            protokoll.schreibe(new Protokoll.Aenderung(ich, GEAENDERT, dokument, null, bisher, neu, null));
        }
    }

    private void speichere(UUID dokument, Erwartungsstand stand) {
        Rhythmus rhythmus = stand.rhythmus();
        if (stand.wunsch() == Wunsch.OFFEN || rhythmus == null) {
            jdbc.sql("delete from erwartung where dokument_id = ?")
                    .param(dokument)
                    .update();
            return;
        }
        jdbc.sql("""
                        insert into erwartung (dokument_id, wunsch, rhythmus, entfallen)
                        values (?, ?, ?, cast(cast(? as text[]) as date[]))
                        on conflict (dokument_id) do update
                          set wunsch = excluded.wunsch, rhythmus = excluded.rhythmus,
                              entfallen = excluded.entfallen, geaendert_am = now()
                        """)
                .params(
                        dokument,
                        stand.wunsch().name().toLowerCase(Locale.ROOT),
                        rhythmus.gespeichert(),
                        stand.entfallen().stream().map(LocalDate::toString).toArray(String[]::new))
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
    public Class<Erwartungsstand> stand() {
        return Erwartungsstand.class;
    }

    @Override
    public Text text(Eintrag<Erwartungsstand> eintrag) {
        Erwartungsstand vorher = eintrag.vorher() == null ? Erwartungsstand.LEER : eintrag.vorher();
        Erwartungsstand nachher = eintrag.nachher();
        if (vorher.wunsch() == nachher.wunsch()) {
            return nachher.entfallen().size() > vorher.entfallen().size()
                    ? Text.von("verlauf.erwartungEntfallen")
                    : Text.von("verlauf.erwartungFehltDoch");
        }
        return switch (nachher.wunsch()) {
            case ERINNERN -> Text.von("verlauf.erwartungAn");
            case AUS -> Text.von("verlauf.erwartungAus");
            case OFFEN -> Text.von("verlauf.erwartungOffen");
        };
    }

    @Override
    public String gegenstand(Eintrag<Erwartungsstand> eintrag) {
        return "erwartung";
    }

    @Override
    public boolean ruecknehmbar() {
        return true;
    }

    @Override
    public @Nullable Hindernis hindernis(UUID ich, Eintrag<Erwartungsstand> eintrag) {
        return stand(eintrag.dokument()).equals(eintrag.nachher()) ? null : Hindernis.inzwischenAnders();
    }

    @Override
    public void nimmZurueck(UUID ich, Eintrag<Erwartungsstand> eintrag, boolean sichtBestaetigt) {
        sperre(eintrag.dokument());
        Erwartungsstand vorher = eintrag.vorher() == null ? Erwartungsstand.LEER : eintrag.vorher();
        speichere(eintrag.dokument(), vorher);
        protokoll.schreibe(new Protokoll.Aenderung(
                ich, GEAENDERT, eintrag.dokument(), null, eintrag.nachher(), vorher, eintrag.id()));
    }
}
