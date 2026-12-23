package io.github.damaurer.wuehlmaus.auftraege;

import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import java.sql.Types;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Nimmt Hintergrundarbeit an. Nur mit {@code Zugriff.alsDienst}: Die Personenrolle hat keine Rechte
 * an der Tabelle.
 */
@Component
public class Auftraege {

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final Auftragsarten arten;

    Auftraege(JdbcClient jdbc, JsonMapper json, Auftragsarten arten) {
        this.jdbc = jdbc;
        this.json = json;
        this.arten = arten;
    }

    /**
     * Nimmt an einer laufenden Transaktion teil: Wird sie zurückgerollt, gibt es auch den Auftrag nicht.
     *
     * @return {@code false}, wenn es schon einen Auftrag mit demselben Kennzeichen gibt, egal in
     *     welchem Zustand. Dann ändert sich nichts.
     */
    public boolean stelleEin(NeuerAuftrag neu) {
        Instant fruehestens = neu.fruehestens();
        return jdbc.sql("""
                        insert into auftrag (art, angaben, vorrang, braucht_llm, einmalig, fruehestens_am)
                        values (:art, :angaben::jsonb, :vorrang, :brauchtLlm, :einmalig, coalesce(:fruehestens, now()))
                        on conflict (einmalig) do nothing
                        """)
                        .param("art", neu.art())
                        .param("angaben", json.writeValueAsString(neu.angaben()))
                        .param("vorrang", neu.vorrang())
                        .param("brauchtLlm", arten.zu(neu.art()).brauchtLlm())
                        .param("einmalig", neu.einmalig(), Types.VARCHAR)
                        .param(
                                "fruehestens",
                                fruehestens == null ? null : fruehestens.atOffset(ZoneOffset.UTC),
                                Types.TIMESTAMP_WITH_TIMEZONE)
                        .update()
                == 1;
    }

    /** Gibt einem gescheiterten Auftrag wieder alle Versuche, etwa nachdem die Ursache behoben ist. */
    public void versucheErneut(UUID id) {
        int geaendert = jdbc.sql("""
                        update auftrag set zustand = 'bereit', versuche = 0, fruehestens_am = now(), beendet_am = null
                         where id = ? and zustand = 'gescheitert'
                        """).param(id).update();
        if (geaendert == 0) {
            throw new NichtGefunden();
        }
    }

    /** Sagt, dass Aufträge endgültig gescheitert sind, ohne Inhalte daraus. */
    public Optional<String> hinweis() {
        long anzahl = jdbc.sql("select count(*) from auftrag where zustand = 'gescheitert'")
                .query(Long.class)
                .single();
        return anzahl == 0
                ? Optional.empty()
                : Optional.of(("Aufgaben im Hintergrund, die auch nach mehreren Versuchen gescheitert sind: %d."
                                + " Alles andere läuft weiter. Näheres steht im Protokoll des Backends.")
                        .formatted(anzahl));
    }
}
