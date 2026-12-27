package io.github.damaurer.wuehlmaus.modelle;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Was zum Wecken in der Tabelle {@code einstellung} steht. Nur in {@code Zugriff.alsDienst}. */
@Component
class Weckspeicher {

    private static final String EINSTELLUNG = "llm_wecken";
    private static final String VERLAUF = "llm_wecken_verlauf";

    enum Anlass {
        FRAGE,
        AUFGABEN,
        TEST
    }

    enum Ergebnis {
        LAEUFT,
        BEREIT,
        /** Vom Rechner kam nichts. */
        KEINE_ANTWORT,
        /** Er ist wach, aber das LLM antwortet nicht. */
        OHNE_LLM,
        OHNE_WECKER,
        OHNE_NETZ
    }

    /**
     * @param bis dann gilt der Versuch als gescheitert
     * @param schonWach der Rechner antwortete schon vor dem Signal
     * @param wachAm seitdem antwortet er, fehlt vorher
     * @param endeAm bei Erfolg seit wann das LLM bereit ist, fehlt, solange der Versuch läuft
     */
    record Versuch(
            Anlass anlass,
            Ergebnis ergebnis,
            Instant beginn,
            Instant bis,
            boolean schonWach,
            @Nullable Instant wachAm,
            @Nullable Instant endeAm) {

        boolean gescheitert() {
            return ergebnis != Ergebnis.LAEUFT && ergebnis != Ergebnis.BEREIT;
        }
    }

    /**
     * Was über einen Neustart hinweg gilt.
     *
     * @param letzterTermin an diesem Tag ist das tägliche Wecken erledigt
     * @param vergebensSeit seitdem fehlt das LLM, obwohl es da sein sollte
     */
    record Verlauf(
            @Nullable Versuch letzter,
            @Nullable LocalDate letzterTermin,
            @Nullable Instant vergebensSeit) {

        static final Verlauf LEER = new Verlauf(null, null, null);
    }

    private final JdbcClient jdbc;
    private final JsonMapper json;

    Weckspeicher(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    Optional<Weckeinstellung> lies() {
        return lies(EINSTELLUNG, Weckeinstellung.class);
    }

    Verlauf verlauf() {
        return lies(VERLAUF, Verlauf.class).orElse(Verlauf.LEER);
    }

    /** Was mit der bisherigen Einstellung geschah, gilt für die neue nicht. */
    void schreibe(Weckeinstellung einstellung) {
        loesche();
        jdbc.sql("insert into einstellung (schluessel, wert) values (?, ?::jsonb)")
                .params(EINSTELLUNG, json.writeValueAsString(einstellung))
                .update();
    }

    /** Ohne Einstellung geschieht nichts: Sie wurde gerade entfernt. */
    void schreibe(Verlauf verlauf) {
        jdbc.sql("""
                        insert into einstellung (schluessel, wert)
                        select ?, ?::jsonb where exists (select from einstellung where schluessel = ?)
                        on conflict (schluessel) do update set wert = excluded.wert
                        """)
                .params(VERLAUF, json.writeValueAsString(verlauf), EINSTELLUNG)
                .update();
    }

    void loesche() {
        jdbc.sql("delete from einstellung where schluessel in (?, ?)")
                .params(EINSTELLUNG, VERLAUF)
                .update();
    }

    private <T> Optional<T> lies(String schluessel, Class<T> art) {
        return jdbc.sql("select wert from einstellung where schluessel = ?")
                .param(schluessel)
                .query(String.class)
                .optional()
                .map(wert -> json.readValue(wert, art));
    }
}
