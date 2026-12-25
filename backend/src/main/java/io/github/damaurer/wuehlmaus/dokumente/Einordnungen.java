package io.github.damaurer.wuehlmaus.dokumente;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.mapping;
import static java.util.stream.Collectors.toList;
import static java.util.stream.Collectors.toMap;

import io.github.damaurer.wuehlmaus.dokumente.Zuordnungen.Grund;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Liest, wie Dokumente eingeordnet sind und was Menschen dazu entschieden haben. Welche Dokumente die Person
 * sehen darf, prüft der Aufrufer.
 */
@Component
public class Einordnungen {

    /** Für Abfragen mit {@code zuordnung z} und dem Parameter {@code jetzt}. */
    static final String OFFEN = " z.zustand = 'vorgeschlagen' and z.frist_bis > :jetzt ";

    /** Ob ein Vorschlag schon als angenommen eingetragen ist, macht keinen Unterschied. */
    private static final String ZUSTAND = """
            case when z.zustand = 'vorgeschlagen' and z.frist_bis <= :jetzt then 'automatisch' else z.zustand end
            as zustand
            """;

    /** Steht kleingeschrieben in der Datenbank. */
    public enum Zustand {
        /** Bis zum Ende der Frist kann man sich umentscheiden, muss aber nicht. */
        VORGESCHLAGEN,
        BESTAETIGT,
        /** Ein Mensch hat den Ordner gewählt. */
        GEAENDERT,
        /** Die Frist ist ohne Einspruch vorbei. */
        AUTOMATISCH,
        /** Danach kam eine andere. */
        ERSETZT
    }

    /**
     * @param besitzerId fehlt bei gemeinsam
     * @param besitzer Name, fehlt bei gemeinsam
     * @param jahr fehlt, wenn es sich erst beim Verschieben ergibt oder die Kategorie keines hat
     */
    public record Alternative(
            @Nullable UUID besitzerId,
            @Nullable String besitzer,
            String kategorie,
            @Nullable Integer jahr) {}

    /**
     * Wie ein Dokument jetzt eingeordnet ist.
     *
     * @param id gehört zu jeder Entscheidung. So ist sicher, dass sie genau diese Einordnung meint
     * @param fristBis nur solange sie vorgeschlagen ist
     * @param entschiedenVon Name, fehlt, wenn sie von selbst entstand und niemand sie bestätigt hat
     * @param teilweiseGelesen die Wühlmaus hat dafür nur den Anfang und Überschriften gelesen
     * @param alternativen wohin es auch gepasst hätte, das Wahrscheinlichste zuerst
     */
    public record Einordnung(
            UUID id,
            Zustand zustand,
            @Nullable Instant fristBis,
            @Nullable String entschiedenVon,
            boolean unsicher,
            boolean teilweiseGelesen,
            List<Grund> gruende,
            List<Alternative> alternativen) {}

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final Clock uhr;

    Einordnungen(JdbcClient jdbc, JsonMapper json, Clock uhr) {
        this.jdbc = jdbc;
        this.json = json;
        this.uhr = uhr;
    }

    OffsetDateTime jetzt() {
        return OffsetDateTime.now(uhr);
    }

    /** Je Dokument die jetzige. Wer noch keine hat, fehlt. */
    Map<UUID, Einordnung> zu(Collection<UUID> dokumente) {
        record Zeile(UUID dokument, Einordnung einordnung) {}
        record Moeglich(UUID dokument, Alternative alternative) {}
        UUID[] ids = dokumente.toArray(UUID[]::new);
        Map<UUID, List<Alternative>> alternativen = jdbc
                .sql("""
                        select z.dokument_id, p.id as besitzer_id, p.name as besitzer, k.name as kategorie, a.jahr
                          from zuordnung z join zuordnung_alternative a on a.zuordnung_id = z.id
                          join kategorie k on k.id = a.kategorie_id left join person p on p.id = a.person_id
                         where z.dokument_id = any (?) and z.zustand <> 'ersetzt' order by a.nr
                        """)
                .param(ids)
                .query((satz, nr) -> new Moeglich(
                        satz.getObject("dokument_id", UUID.class),
                        new Alternative(
                                satz.getObject("besitzer_id", UUID.class),
                                satz.getString("besitzer"),
                                satz.getString("kategorie"),
                                satz.getObject("jahr", Integer.class))))
                .list()
                .stream()
                .collect(groupingBy(Moeglich::dokument, mapping(Moeglich::alternative, toList())));
        return jdbc
                .sql("select z.id, z.dokument_id, z.frist_bis, z.unsicher, z.teilweise_gelesen, z.gruende, p.name, "
                        + ZUSTAND + """
                          from zuordnung z left join person p on p.id = z.person_id
                         where z.dokument_id = any (:dokumente) and z.zustand <> 'ersetzt'
                        """)
                .param("jetzt", jetzt())
                .param("dokumente", ids)
                .query((satz, nr) -> {
                    UUID dokument = satz.getObject("dokument_id", UUID.class);
                    Zustand zustand = Zustand.valueOf(satz.getString("zustand").toUpperCase(Locale.ROOT));
                    return new Zeile(
                            dokument,
                            new Einordnung(
                                    satz.getObject("id", UUID.class),
                                    zustand,
                                    zustand == Zustand.VORGESCHLAGEN ? zeitpunkt(satz, "frist_bis") : null,
                                    satz.getString("name"),
                                    satz.getBoolean("unsicher"),
                                    satz.getBoolean("teilweise_gelesen"),
                                    List.of(json.readValue(satz.getString("gruende"), Grund[].class)),
                                    alternativen.getOrDefault(dokument, List.of())));
                })
                .list()
                .stream()
                .collect(toMap(Zeile::dokument, Zeile::einordnung));
    }

    private static @Nullable Instant zeitpunkt(ResultSet satz, String spalte) throws SQLException {
        OffsetDateTime wert = satz.getObject(spalte, OffsetDateTime.class);
        return wert == null ? null : wert.toInstant();
    }
}
