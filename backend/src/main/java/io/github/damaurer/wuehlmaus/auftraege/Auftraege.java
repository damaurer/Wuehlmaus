package io.github.damaurer.wuehlmaus.auftraege;

import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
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
    void versucheErneut(UUID id) {
        int geaendert = jdbc.sql("""
                        update auftrag set zustand = 'bereit', versuche = 0, fruehestens_am = now(), beendet_am = null,
                               wiederholt_am = now()
                         where id = ? and zustand = 'gescheitert' and verworfen_am is null
                        """).param(id).update();
        if (geaendert == 0) {
            throw new NichtGefunden();
        }
    }

    /**
     * Wie {@link #versucheErneut(UUID)}, für alle gescheiterten Aufträge einer Art und ohne dass es jemand angestoßen
     * hat. Verworfene bleiben, wie sie sind.
     */
    public void versucheAlleErneut(String art) {
        jdbc.sql("""
                        update auftrag set zustand = 'bereit', versuche = 0, fruehestens_am = now(), beendet_am = null
                         where art = ? and zustand = 'gescheitert' and verworfen_am is null
                        """).param(art).update();
    }

    /**
     * Wie {@link #versucheErneut(UUID)}, für gescheiterte Aufträge zu einer bestimmten Sache. Sie kommen
     * vor allem an die Reihe, was von selbst läuft, denn jemand wartet darauf. Auch verworfene laufen dann wieder.
     *
     * @return wie viele es waren
     */
    public int versucheErneut(String art, String angabe, String wert) {
        return jdbc.sql("""
                        update auftrag set zustand = 'bereit', versuche = 0, fruehestens_am = now(), beendet_am = null,
                               verworfen_am = null, vorrang = least(vorrang, ?)
                         where art = ? and zustand = 'gescheitert' and angaben ->> ? = ?
                        """)
                .params(NeuerAuftrag.NORMALER_VORRANG, art, angabe, wert)
                .update();
    }

    /** Wartende Aufträge dieser Art kommen spätestens mit diesem Vorrang an die Reihe. */
    public void zieheVor(String art, int vorrang) {
        jdbc.sql("update auftrag set vorrang = :vorrang where art = :art and zustand = 'bereit' and vorrang > :vorrang")
                .param("vorrang", vorrang)
                .param("art", art)
                .update();
    }

    /** Ob ein Auftrag dieser Art noch wartet oder gerade läuft. */
    public boolean offen(String art) {
        return jdbc.sql("select exists (select from auftrag where art = ? and zustand in ('bereit', 'laeuft'))")
                .param(art)
                .query(Boolean.class)
                .single();
    }

    /** Ob ein Auftrag dieser Art gerade läuft oder jetzt an der Reihe ist, also nicht erst später. */
    public boolean faellig(String art) {
        return jdbc.sql("""
                        select exists (select from auftrag
                         where art = ? and (zustand = 'laeuft' or zustand = 'bereit' and fruehestens_am <= now()))
                        """).param(art).query(Boolean.class).single();
    }

    /** Wie viele Dokumente gerade Arbeit für das LLM haben. Arbeit ohne Dokument zählt je Auftrag. */
    public long wartenAufDasLlm() {
        return jdbc.sql("""
                        select count(distinct coalesce(angaben ->> 'dokument', id::text)) from auftrag
                         where braucht_llm and zustand = 'bereit' and fruehestens_am <= now()
                        """).query(Long.class).single();
    }

    /** Ob gerade ein Auftrag für das LLM läuft oder an der Reihe ist. */
    public boolean arbeitFuerDasLlm() {
        return jdbc.sql("""
                        select exists (select from auftrag where braucht_llm
                           and (zustand = 'laeuft' or zustand = 'bereit' and fruehestens_am <= now()))
                        """).query(Boolean.class).single();
    }

    /** Sagt, dass Aufträge endgültig gescheitert und nicht verworfen sind, ohne Inhalte daraus. */
    public Optional<Text> hinweis() {
        long anzahl = jdbc.sql("select count(*) from auftrag where zustand = 'gescheitert' and verworfen_am is null")
                .query(Long.class)
                .single();
        return anzahl == 0 ? Optional.empty() : Optional.of(Text.von("zustand.auftraegeGescheitert", "anzahl", anzahl));
    }
}
