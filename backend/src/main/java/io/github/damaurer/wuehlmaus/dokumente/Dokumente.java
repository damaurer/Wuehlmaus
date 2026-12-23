package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Liest Dokumente im Namen einer Person.
 *
 * <p>Jede Abfrage enthält {@link #SICHTBAR} und prüft die Rechte damit selbst. Der Zeilenschutz der
 * Datenbank ist das zweite Netz, falls die Bedingung einmal fehlt.
 */
@Component
public class Dokumente {

    /** Für Abfragen mit {@code dokument d} und dem Parameter {@code ich}. */
    static final String SICHTBAR = """
            (not d.beschraenkt or exists (
              select from dokument_sichtbar s where s.dokument_id = d.id and s.person_id = :ich))
            """;

    /** Gemeinsame zählen für alle. Im Eingang steht der Besitzer noch nicht fest, bis dahin zählt der Einlieferer. */
    private static final String GEHOERT = """
            (cast(:besitzer as uuid) is null or d.gemeinsam
              or (d.ordner_id is null and d.eingeliefert_von = :besitzer)
              or exists (select from dokument_besitzer b where b.dokument_id = d.id and b.person_id = :besitzer))
            """;

    private static final int JE_SEITE = 50;

    /**
     * @param nummer bleibt gleich, auch wenn die Datei umzieht
     * @param ordnerId fehlt, solange das Dokument im Eingang liegt
     */
    public record Dokument(
            UUID id, long nummer, String titel, @Nullable UUID ordnerId, boolean gemeinsam, Instant erstelltAm) {}

    /** @param gesamt Anzahl über alle Seiten, nur sichtbare */
    public record Dokumentliste(long gesamt, List<Dokument> dokumente) {}

    private final JdbcClient jdbc;

    Dokumente(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Neueste zuerst.
     *
     * @param besitzer nur Dokumente dieser Person samt den gemeinsamen, {@code null} für alle
     * @param seite beginnt bei 0
     */
    public Dokumentliste liste(UUID ich, @Nullable UUID besitzer, int seite) {
        String auswahl = " from dokument d where " + SICHTBAR + " and " + GEHOERT;
        long gesamt = jdbc.sql("select count(*)" + auswahl)
                .param("ich", ich)
                .param("besitzer", besitzer)
                .query(Long.class)
                .single();
        List<Dokument> dokumente = jdbc.sql("select d.*" + auswahl + " order by d.nummer desc limit :anzahl offset :ab")
                .param("ich", ich)
                .param("besitzer", besitzer)
                .param("anzahl", JE_SEITE)
                .param("ab", (long) Math.max(seite, 0) * JE_SEITE)
                .query(Dokumente::lies)
                .list();
        return new Dokumentliste(gesamt, dokumente);
    }

    /** Wirft {@link NichtGefunden} auch dann, wenn es das Dokument gibt und die Person es nicht sehen darf. */
    public Dokument finde(UUID ich, long nummer) {
        return jdbc.sql("select d.* from dokument d where d.nummer = :nummer and " + SICHTBAR)
                .param("ich", ich)
                .param("nummer", nummer)
                .query(Dokumente::lies)
                .optional()
                .orElseThrow(NichtGefunden::new);
    }

    /** Die sichtbaren unter diesen Dokumenten, in beliebiger Reihenfolge. */
    public List<Dokument> finde(UUID ich, Collection<UUID> ids) {
        return jdbc.sql("select d.* from dokument d where d.id = any (:ids) and " + SICHTBAR)
                .param("ich", ich)
                .param("ids", ids.toArray(UUID[]::new))
                .query(Dokumente::lies)
                .list();
    }

    private static Dokument lies(ResultSet satz, int zeile) throws SQLException {
        return new Dokument(
                satz.getObject("id", UUID.class),
                satz.getLong("nummer"),
                satz.getString("titel"),
                satz.getObject("ordner_id", UUID.class),
                satz.getBoolean("gemeinsam"),
                satz.getObject("erstellt_am", OffsetDateTime.class).toInstant());
    }
}
