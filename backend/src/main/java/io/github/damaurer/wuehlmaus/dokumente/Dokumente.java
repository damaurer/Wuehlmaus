package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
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

    /** Alles aus der Tabelle samt dem Ort der Datei. Eigene Ablage vor Bestand, wie {@link Originale#zu}. */
    private static final String SPALTEN = """
            select d.*, (select f.pfad from datei f where f.dokument_id = d.id and f.vermisst_seit is null
                          order by f.ablage_id is null, f.id limit 1) as pfad
            """;

    /**
     * @param nummer bleibt gleich, auch wenn die Datei umzieht
     * @param ordnerId fehlt, solange das Dokument im Eingang liegt
     * @param erstelltAm wann es in die Wühlmaus kam
     * @param pfad wo die Datei liegt, vom Ordner der Ablage oder des Bestands aus. Fehlt, wenn sie gerade
     *     nirgends zu finden ist
     */
    public record Dokument(
            UUID id,
            long nummer,
            String titel,
            @Nullable UUID ordnerId,
            boolean gemeinsam,
            Instant erstelltAm,
            @Nullable String pfad) {}

    /** Auf welchem Weg ein Dokument kam. Steht kleingeschrieben in der Datenbank. */
    public enum Quellenart {
        ORDNER,
        /** Der Ordner mit Dokumenten, die es schon vor der Wühlmaus gab */
        BESTAND
    }

    /**
     * @param eigene liegt in der eigenen Ablage, sonst dort, wo sie herkommt
     * @param vermisstSeit fehlt, solange die Datei an ihrem Platz ist
     */
    public record Dateiort(
            String pfad,
            boolean eigene,
            long groesse,
            @Nullable Instant vermisstSeit) {}

    public record Eingang(Quellenart quelle, Instant am) {}

    /**
     * @param besitzer Namen, leer bei gemeinsamen und solange es niemandem zugeordnet ist
     * @param dateien alle mit demselben Inhalt, die für {@link Dokument#pfad} maßgebliche zuerst
     * @param eingaenge der erste zuerst, mehrere, wenn derselbe Inhalt öfter kam
     */
    public record Einzelheiten(
            Dokument dokument,
            List<String> besitzer,
            @Nullable String eingeliefertVon,
            List<Dateiort> dateien,
            List<Eingang> eingaenge) {}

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
        List<Dokument> dokumente = jdbc.sql(SPALTEN + auswahl + " order by d.nummer desc limit :anzahl offset :ab")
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
        return jdbc.sql(SPALTEN + " from dokument d where d.nummer = :nummer and " + SICHTBAR)
                .param("ich", ich)
                .param("nummer", nummer)
                .query(Dokumente::lies)
                .optional()
                .orElseThrow(NichtGefunden::new);
    }

    /** Wie {@link #finde(UUID, long)}, dazu Besitzer, Herkunft und alle Orte der Datei. */
    public Einzelheiten einzelheiten(UUID ich, long nummer) {
        Dokument dokument = finde(ich, nummer);
        List<String> besitzer =
                jdbc.sql("""
                        select p.name from dokument_besitzer b join person p on p.id = b.person_id
                         where b.dokument_id = ? order by lower(p.name)
                        """).param(dokument.id()).query(String.class).list();
        String eingeliefertVon = jdbc.sql(
                        "select p.name from dokument d join person p on p.id = d.eingeliefert_von where d.id = ?")
                .param(dokument.id())
                .query(String.class)
                .optional()
                .orElse(null);
        List<Dateiort> dateien = jdbc.sql("""
                        select pfad, ablage_id is not null as eigene, groesse, vermisst_seit from datei
                         where dokument_id = ? order by vermisst_seit is not null, ablage_id is null, id
                        """)
                .param(dokument.id())
                .query((satz, zeile) -> new Dateiort(
                        satz.getString("pfad"),
                        satz.getBoolean("eigene"),
                        satz.getLong("groesse"),
                        zeitpunkt(satz, "vermisst_seit")))
                .list();
        List<Eingang> eingaenge = jdbc.sql("""
                        select q.art, h.eingegangen_am from herkunft h join quelle q on q.id = h.quelle_id
                         where h.dokument_id = ? order by h.eingegangen_am, h.id
                        """)
                .param(dokument.id())
                .query((satz, zeile) -> new Eingang(
                        Quellenart.valueOf(satz.getString("art").toUpperCase(Locale.ROOT)),
                        zeitpunkt(satz, "eingegangen_am")))
                .list();
        return new Einzelheiten(dokument, besitzer, eingeliefertVon, dateien, eingaenge);
    }

    private static @Nullable Instant zeitpunkt(ResultSet satz, String spalte) throws SQLException {
        OffsetDateTime wert = satz.getObject(spalte, OffsetDateTime.class);
        return wert == null ? null : wert.toInstant();
    }

    /** Die sichtbaren unter diesen Dokumenten, in beliebiger Reihenfolge. */
    public List<Dokument> finde(UUID ich, Collection<UUID> ids) {
        return jdbc.sql(SPALTEN + " from dokument d where d.id = any (:ids) and " + SICHTBAR)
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
                satz.getObject("erstellt_am", OffsetDateTime.class).toInstant(),
                satz.getString("pfad"));
    }
}
