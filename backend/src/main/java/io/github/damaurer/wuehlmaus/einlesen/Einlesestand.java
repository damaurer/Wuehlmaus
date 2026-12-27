package io.github.damaurer.wuehlmaus.einlesen;

import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.texte.Neulesen;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Wie weit das Einlesen ist und was nicht ging, für die angemeldete Person.
 *
 * <p>Die Datenbankfunktion {@code einlesestand} prüft die Rechte und gilt für die Person der Verbindung.
 */
@Component
public class Einlesestand {

    private static final int JE_SEITE = 50;

    /**
     * Zählt Dokumente. Mehrere Dateien mit demselben Inhalt sind eines.
     *
     * @param gefunden die Summe der übrigen
     * @param wartend auch, wenn noch Seiten vom Bild abzulesen sind
     * @param vonHand nicht lesbar, aber jemand hat Titel und Kategorie angegeben
     */
    public record Stand(long gefunden, long gelesen, long wartend, long gescheitert, long vonHand) {}

    /** Steht kleingeschrieben in der Datenbank. */
    public enum Grund {
        PASSWORT,
        BESCHAEDIGT,
        /** Ein Format, aus dem sich kein Text lesen lässt */
        UNBEKANNT,
        ZU_GROSS,
        /** Das Lesen hat zu lange gedauert oder zu viel Speicher gebraucht */
        ABGEBROCHEN,
        /** Lesbar, aber es steht nichts darin, etwa ein Landschaftsfoto */
        OHNE_TEXT,
        /** Die Datei ließ sich auch nach mehreren Versuchen nicht öffnen, meist fehlen Rechte */
        NICHT_GEHOLT,
        /** Die Texterkennung ist auch nach mehreren Versuchen gescheitert */
        NICHT_ABGELESEN,
        /** Verschwunden, bevor sie gelesen war. Kommt sie wieder, geht es von selbst weiter */
        DATEI_FEHLT
    }

    /**
     * @param nummer fehlt, wenn aus der Datei noch kein Dokument geworden ist
     * @param titel ohne Dokument der Name der Datei
     */
    public record Gescheitert(
            UUID id,
            @Nullable Long nummer,
            String titel,
            @Nullable String pfad,
            Grund grund,
            @Nullable Instant seit) {}

    /** @param gesamt Anzahl über alle Seiten */
    public record Gescheiterte(long gesamt, List<Gescheitert> eintraege) {}

    private final JdbcClient jdbc;
    private final Auftraege auftraege;
    private final Neulesen neulesen;
    private final TransactionTemplate transaktion;

    Einlesestand(JdbcClient jdbc, Auftraege auftraege, Neulesen neulesen, TransactionTemplate transaktion) {
        this.jdbc = jdbc;
        this.auftraege = auftraege;
        this.neulesen = neulesen;
        this.transaktion = transaktion;
    }

    public Stand stand() {
        Map<String, Long> anzahl = new HashMap<>();
        jdbc.sql("select zustand, count(*) as anzahl from einlesestand() group by zustand")
                .query(satz -> {
                    anzahl.put(satz.getString("zustand"), satz.getLong("anzahl"));
                });
        return new Stand(
                anzahl.values().stream().mapToLong(Long::longValue).sum(),
                anzahl.getOrDefault("gelesen", 0L),
                anzahl.getOrDefault("wartend", 0L),
                anzahl.getOrDefault("gescheitert", 0L),
                anzahl.getOrDefault("von_hand", 0L));
    }

    /**
     * Die neuesten zuerst.
     *
     * @param seite beginnt bei 0
     */
    public Gescheiterte gescheiterte(int seite) {
        long gesamt = jdbc.sql("select count(*) from einlesestand() where zustand = 'gescheitert'")
                .query(Long.class)
                .single();
        List<Gescheitert> eintraege = jdbc.sql("""
                        select * from einlesestand() where zustand = 'gescheitert'
                         order by seit desc nulls last, id limit ? offset ?
                        """)
                .params(JE_SEITE, (long) Math.max(seite, 0) * JE_SEITE)
                .query((satz, zeile) -> {
                    OffsetDateTime seit = satz.getObject("seit", OffsetDateTime.class);
                    return new Gescheitert(
                            satz.getObject("id", UUID.class),
                            satz.getObject("nummer", Long.class),
                            satz.getString("titel"),
                            satz.getString("pfad"),
                            Grund.valueOf(satz.getString("grund").toUpperCase(Locale.ROOT)),
                            seit == null ? null : seit.toInstant());
                })
                .list();
        return new Gescheiterte(gesamt, eintraege);
    }

    /**
     * Beginnt für einen Eintrag aus {@link #gescheiterte} von vorn. Wirft {@link NichtGefunden}, wenn er
     * nicht mehr dort steht, auch beim zweiten von zwei Aufrufen.
     */
    public void versucheErneut(UUID id) {
        boolean gescheitert = jdbc.sql(
                        "select exists (select from einlesestand() where id = ? and zustand = 'gescheitert')")
                .param(id)
                .query(Boolean.class)
                .single();
        if (!gescheitert) {
            throw new NichtGefunden();
        }
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            // Die Id gehört zu einem Fund oder zu einem Dokument, dann auch zu Funden seiner Dateien.
            List<UUID> funde = jdbc.sql("""
                            select u.id from fund u left join datei f on f.quelle_id = u.quelle_id and f.pfad = u.pfad
                             where u.id = :id or f.dokument_id = :id
                            """).param("id", id).query(UUID.class).list();
            int neu = 0;
            for (UUID fund : funde) {
                neu += auftraege.versucheErneut(Dateiaufnahme.NAME, Dateiaufnahme.FUND, fund.toString());
            }
            // Kommt die Datei neu herein, wird sie danach ohnehin gelesen.
            if (neu == 0) {
                neulesen.veranlasse(id);
            }
            return null;
        }));
    }
}
