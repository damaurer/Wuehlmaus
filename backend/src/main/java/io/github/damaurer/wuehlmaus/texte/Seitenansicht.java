package io.github.damaurer.wuehlmaus.texte;

import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import java.io.IOException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Zeigt ein Dokument Seite für Seite im Namen einer Person.
 *
 * <p>PDF und Bilder zeichnet das Backend, der Browser bekommt nur fertige Bilder. So sieht jedes Format
 * auf jedem Gerät gleich aus, und keine fremde Datei wird im Browser ausgeführt.
 */
@Component
public class Seitenansicht {

    /**
     * @param ergebnis fehlt, solange das Dokument noch nicht gelesen ist
     * @param unvollstaendig es gibt mehr Text oder Seiten, als gelesen wurde
     * @param alsBild ob sich die Seiten ansehen lassen. Sonst gibt es nur ihren Text
     * @param rechnungsseite auf dieser steht die lesbare Ansicht einer E-Rechnung, nie als Bild. Fehlt bei allen
     *     anderen Dokumenten
     */
    public record Inhalt(
            Lesung.@Nullable Ergebnis ergebnis,
            boolean unvollstaendig,
            @Nullable Instant gelesenAm,
            int seiten,
            boolean alsBild,
            @Nullable Integer rechnungsseite) {}

    /**
     * @param wartet der Text wird noch vom Bild abgelesen
     * @param unsicher der abgelesene Text enthält wahrscheinlich Fehler
     * @param woerter je Wort Anfang und Ende in {@code text}, dann links, oben, rechts und unten auf dem
     *     Bild der Seite, in Zehntausendsteln ihrer Breite und Höhe. Fehlt, wenn die Lage unbekannt ist
     */
    public record Seiteninhalt(String text, boolean wartet, boolean unsicher, int @Nullable [][] woerter) {}

    private final JdbcClient jdbc;
    private final Dokumente dokumente;
    private final Sofortarbeit sofortarbeit;
    private final Leseprozesse leseprozesse;
    private final JsonMapper json;

    Seitenansicht(
            JdbcClient jdbc,
            Dokumente dokumente,
            Sofortarbeit sofortarbeit,
            Leseprozesse leseprozesse,
            JsonMapper json) {
        this.jdbc = jdbc;
        this.dokumente = dokumente;
        this.sofortarbeit = sofortarbeit;
        this.leseprozesse = leseprozesse;
        this.json = json;
    }

    public Inhalt inhalt(UUID ich, long nummer) {
        UUID dokument = dokumente.finde(ich, nummer).id();
        return jdbc.sql("""
                        select t.ergebnis, coalesce(t.unvollstaendig, false) as unvollstaendig, t.gelesen_am,
                               (select count(*) from seite s where s.dokument_id = d.id) as seiten,
                               exists (select from datei f where f.dokument_id = d.id
                                          and (f.mime = 'application/pdf' or f.mime like 'image/%')) as als_bild,
                               (select r.seite from erechnung r where r.dokument_id = d.id) as rechnungsseite
                          from dokument d left join textstand t on t.dokument_id = d.id where d.id = ?
                        """)
                .param(dokument)
                .query((satz, zeile) -> {
                    String ergebnis = satz.getString("ergebnis");
                    OffsetDateTime gelesenAm = satz.getObject("gelesen_am", OffsetDateTime.class);
                    return new Inhalt(
                            ergebnis == null ? null : Lesung.Ergebnis.valueOf(ergebnis.toUpperCase(Locale.ROOT)),
                            satz.getBoolean("unvollstaendig"),
                            gelesenAm == null ? null : gelesenAm.toInstant(),
                            satz.getInt("seiten"),
                            satz.getBoolean("als_bild"),
                            satz.getObject("rechnungsseite", Integer.class));
                })
                .optional()
                .orElseThrow(NichtGefunden::new);
    }

    /** @param nr beginnt bei 1 */
    public Seiteninhalt seite(UUID ich, long nummer, int nr) {
        UUID dokument = dokumente.finde(ich, nummer).id();
        return jdbc.sql(
                        "select text, gewinnung is null as wartet, unsicher, woerter from seite where dokument_id = ? and nr = ?")
                .params(dokument, nr)
                .query((satz, zeile) -> {
                    String woerter = satz.getString("woerter");
                    return new Seiteninhalt(
                            satz.getString("text"),
                            satz.getBoolean("wartet"),
                            satz.getBoolean("unsicher"),
                            woerter == null ? null : json.readValue(woerter, int[][].class));
                })
                .optional()
                .orElseThrow(NichtGefunden::new);
    }

    /** Die erste Seite in klein, als JPEG. Wirft {@link NichtGefunden}, wenn es kein Vorschaubild gibt. */
    public byte[] vorschau(UUID ich, long nummer) {
        return jdbc.sql("select jpeg from vorschau where dokument_id = ?")
                .param(dokumente.finde(ich, nummer).id())
                .query(byte[].class)
                .optional()
                .orElseThrow(NichtGefunden::new);
    }

    /**
     * Eine Seite als JPEG, aufrecht. Liest die Datei jedes Mal, gespeichert wird das Bild nicht.
     *
     * @param nr beginnt bei 1
     */
    public byte[] bild(UUID ich, long nummer, int nr) throws IOException, InterruptedException {
        UUID dokument = dokumente.finde(ich, nummer).id();
        int drehung = jdbc.sql("""
                        select drehung from seite s where dokument_id = ? and nr = ?
                           and not exists (select from erechnung r where r.dokument_id = s.dokument_id and r.seite = s.nr)
                        """)
                .params(dokument, nr)
                .query(Integer.class)
                .optional()
                .orElseThrow(NichtGefunden::new);
        Text nichtZuZeigen = Text.von("dokument.fehler.seiteNichtZuZeigen");
        return sofortarbeit.mit(dokument, nichtZuZeigen, (kopie, original) -> {
            byte[] jpeg = leseprozesse.zeige(kopie, original.name(), nr, drehung);
            if (jpeg.length == 0) {
                throw Sofortarbeit.gehtNicht(nichtZuZeigen);
            }
            return jpeg;
        });
    }
}
