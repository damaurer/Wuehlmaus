package io.github.damaurer.wuehlmaus.einlesen;

import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import io.github.damaurer.wuehlmaus.ablage.Bestandsordner;
import io.github.damaurer.wuehlmaus.ablage.Dateiablage;
import io.github.damaurer.wuehlmaus.ablage.Quellenordner;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Dokumentaufnahme;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Quellenart;
import io.github.damaurer.wuehlmaus.dokumente.Namen;
import io.github.damaurer.wuehlmaus.dokumente.Ordnerschema;
import io.github.damaurer.wuehlmaus.einlesen.Quellenverzeichnis.Ordner;
import io.github.damaurer.wuehlmaus.personen.Konten.Mitglied;
import java.io.IOException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Woher Dokumente kommen: der Eingang, der Browser, der Bestand und beliebig viele überwachte Ordner. Einrichten darf sie nur der
 * Verwalter. Wechselt selbst zu {@code Zugriff.alsDienst}.
 */
@Component
public class Quellen {

    /** Was ein anderes Modul über seine Art von Quellen weiß. */
    public interface Auskunft {

        Quellenart art();

        /** Warum aus dieser Quelle gerade nichts oder nicht alles ankommt. Läuft in {@code Zugriff.alsDienst}. */
        Optional<Text> problem(UUID quelle);
    }

    private static final String NUR_VERWALTER = "hasRole('VERWALTER')";

    private static final int NAME_HOECHSTENS = 60;

    /** So lange wartet eine Anfrage auf eine Freigabe, die vielleicht gar nicht mehr antwortet. */
    private static final int SEKUNDEN = 5;

    /** Wem gehört, was hier ankommt. Steht kleingeschrieben in der Datenbank. */
    public enum Besitz {
        /** Das entscheidet bei jedem Dokument sein Inhalt */
        INHALT,
        PERSON,
        GEMEINSAM
    }

    /**
     * Gezählt sind nur Dokumente, die die Person sehen darf.
     *
     * @param pfad unter der Ablage oder unter dem Ordner für Quellen, fehlt bei Eingang, Hochgeladenem und Bestand
     * @param person nur bei {@link Besitz#PERSON}
     * @param nachgesehenAm zuletzt ohne Fehler, auf die Minute genau. Fehlt vor dem ersten Mal
     * @param neu in den letzten 30 Tagen, ohne das, was beim ersten Durchsehen schon da war
     * @param gescheitert ließ sich nicht lesen, steht einzeln beim Stand des Einlesens
     * @param problem warum gerade nichts oder nicht alles ankommt
     */
    public record Quelle(
            UUID id,
            Quellenart art,
            String name,
            @Nullable String pfad,
            Besitz besitz,
            @Nullable Mitglied person,
            boolean aktiv,
            @Nullable Instant nachgesehenAm,
            long dokumente,
            long neu,
            @Nullable Instant letztesDokumentAm,
            long gescheitert,
            @Nullable Text problem) {}

    /**
     * Zum Auswählen eines Ordners.
     *
     * @param eingestellt ob es überhaupt einen Ordner für Quellen gibt. Sonst fehlen die übrigen Angaben
     */
    public record Ordnerwahl(boolean eingestellt, List<Unterordner> unterordner) {}

    public record Unterordner(String name, String pfad) {}

    private record Zahlen(
            long dokumente, long neu, @Nullable Instant letztesAm) {
        static final Zahlen KEINE = new Zahlen(0, 0, null);
    }

    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;
    private final Quellenverzeichnis verzeichnis;
    private final Dokumentaufnahme aufnahme;
    private final Quellenordner quellenordner;
    private final Bestandsordner bestand;
    private final Dateiablage dateiablage;
    private final Bestandsueberwachung bestandsueberwachung;
    private final Eingangsueberwachung eingangsueberwachung;
    private final Ordnerueberwachung ordnerueberwachung;
    private final List<Auskunft> auskuenfte;

    Quellen(
            JdbcClient jdbc,
            TransactionTemplate transaktion,
            Quellenverzeichnis verzeichnis,
            Dokumentaufnahme aufnahme,
            Quellenordner quellenordner,
            Bestandsordner bestand,
            Dateiablage dateiablage,
            Bestandsueberwachung bestandsueberwachung,
            Eingangsueberwachung eingangsueberwachung,
            Ordnerueberwachung ordnerueberwachung,
            List<Auskunft> auskuenfte) {
        this.auskuenfte = auskuenfte;
        this.jdbc = jdbc;
        this.transaktion = transaktion;
        this.verzeichnis = verzeichnis;
        this.aufnahme = aufnahme;
        this.quellenordner = quellenordner;
        this.bestand = bestand;
        this.dateiablage = dateiablage;
        this.bestandsueberwachung = bestandsueberwachung;
        this.eingangsueberwachung = eingangsueberwachung;
        this.ordnerueberwachung = ordnerueberwachung;
    }

    /**
     * Für die angemeldete Person. Quellen, die einer anderen gehören, sieht nur der Verwalter, denn schon der Name
     * kann etwas verraten. Ein Postfach sieht nicht einmal er.
     */
    public List<Quelle> alle(UUID ich) {
        Map<UUID, Zahlen> zahlen = zahlen();
        UUID[] gescheiterte = jdbc.sql("select id from einlesestand() where zustand = 'gescheitert'")
                .query(UUID.class)
                .list()
                .toArray(UUID[]::new);
        return Zugriff.alsDienst(() -> {
            legeFesteAn();
            Map<UUID, Long> gescheitert = gescheitert(gescheiterte);
            return jdbc.sql("""
                            select q.*, p.name as person from quelle q left join person p on p.id = q.person_id
                             where (q.person_id is null or q.person_id = :ich or q.art <> 'postfach' and exists (
                                     select from person where id = :ich and rolle = 'verwalter'))
                               and q.getrennt_am is null
                               and (q.art <> 'bestand' or :bestand)
                             order by array_position(array['eingang', 'hochgeladen', 'bestand'], q.art) nulls last, lower(q.name)
                            """)
                    .param("ich", ich)
                    .param("bestand", bestand.quelle().isPresent())
                    .query((satz, zeile) -> {
                        UUID id = satz.getObject("id", UUID.class);
                        return lies(satz, zahlen.getOrDefault(id, Zahlen.KEINE), gescheitert.getOrDefault(id, 0L));
                    })
                    .list();
        });
    }

    private Quelle lies(ResultSet satz, Zahlen zahlen, long gescheitert) throws SQLException {
        UUID id = satz.getObject("id", UUID.class);
        Quellenart art = Quellenart.valueOf(satz.getString("art").toUpperCase(Locale.ROOT));
        UUID person = satz.getObject("person_id", UUID.class);
        boolean aktiv = satz.getBoolean("aktiv");
        return new Quelle(
                id,
                art,
                satz.getString("name"),
                satz.getString("pfad"),
                Besitz.valueOf(satz.getString("besitz").toUpperCase(Locale.ROOT)),
                person == null ? null : new Mitglied(person, satz.getString("person")),
                aktiv,
                zeitpunkt(satz, "nachgesehen_am"),
                zahlen.dokumente(),
                zahlen.neu(),
                zahlen.letztesAm(),
                gescheitert,
                aktiv ? problem(id, art).orElse(null) : null);
    }

    private Optional<Text> problem(UUID id, Quellenart art) {
        return switch (art) {
            case ORDNER -> ordnerueberwachung.problem(id);
            case BESTAND -> bestandsueberwachung.hinweis();
            case POSTFACH ->
                auskuenfte.stream()
                        .filter(auskunft -> auskunft.art() == art)
                        .findFirst()
                        .flatMap(auskunft -> auskunft.problem(id));
            case HOCHGELADEN -> dateiablage.hinweis();
            case EINGANG, EINGANGSORDNER -> dateiablage.hinweis().or(() -> eingangsueberwachung.problem(id));
        };
    }

    private Map<UUID, Zahlen> zahlen() {
        Map<UUID, Zahlen> zahlen = new HashMap<>();
        jdbc.sql("""
                        select h.quelle_id, count(distinct h.dokument_id) as dokumente,
                               count(distinct h.dokument_id) filter (
                                 where not d.altbestand and h.eingegangen_am > now() - interval '30 days') as neu,
                               max(h.eingegangen_am) as letztes_am
                          from herkunft h join dokument d on d.id = h.dokument_id group by h.quelle_id
                        """).query(satz -> {
            zahlen.put(
                    satz.getObject("quelle_id", UUID.class),
                    new Zahlen(satz.getLong("dokumente"), satz.getLong("neu"), zeitpunkt(satz, "letztes_am")));
        });
        return zahlen;
    }

    /** @param ids aus {@code einlesestand}, jede gehört zu einem Dokument oder zu einem Fund */
    private Map<UUID, Long> gescheitert(UUID[] ids) {
        Map<UUID, Long> anzahl = new HashMap<>();
        jdbc.sql("""
                        select quelle_id, count(*) as anzahl from (
                          select quelle_id, dokument_id from herkunft where dokument_id = any (:ids)
                          union
                          select quelle_id, id from fund where id = any (:ids)) group by quelle_id
                        """).param("ids", ids).query(satz -> {
            anzahl.put(satz.getObject("quelle_id", UUID.class), satz.getLong("anzahl"));
        });
        return anzahl;
    }

    /** @param pfad leer für den obersten Ordner */
    @PreAuthorize(NUR_VERWALTER)
    public Ordnerwahl ordner(@Nullable String pfad) {
        if (!quellenordner.eingestellt()) {
            return new Ordnerwahl(false, List.of());
        }
        Ablagepfad ordner = pfad(pfad);
        return new Ordnerwahl(
                true,
                mitGeduld(() -> quellenordner.unterordner(ordner)).stream()
                        .map(kind -> new Unterordner(
                                kind.wert().substring(kind.wert().lastIndexOf('/') + 1), kind.wert()))
                        .toList());
    }

    /**
     * @param art {@link Quellenart#EINGANGSORDNER}, dann entsteht unter dem Eingang ein Ordner mit diesem Namen, oder
     *     {@link Quellenart#ORDNER}
     * @param pfad nur bei {@link Quellenart#ORDNER}
     * @param person nur bei {@link Besitz#PERSON}
     */
    @PreAuthorize(NUR_VERWALTER)
    public UUID legeAn(
            UUID ich,
            @Nullable Quellenart art,
            @Nullable String name,
            @Nullable String pfad,
            @Nullable Besitz besitz,
            @Nullable UUID person) {
        if (art != Quellenart.ORDNER && art != Quellenart.EINGANGSORDNER) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("quellen.fehler.artFehlt"));
        }
        String gueltig = gueltig(name);
        Ablagepfad gewaehlt = art == Quellenart.ORDNER ? pfad(pfad) : null;
        if (gewaehlt != null) {
            mitGeduld(() -> quellenordner.sucheProblem(gewaehlt)).ifPresent(problem -> {
                throw new Abgelehnt(HttpStatus.CONFLICT, problem);
            });
        }
        return mitEindeutigemNamen(() -> {
            // Sonst übersähen sich zwei neue Ordner, die ineinander liegen.
            jdbc.sql("select 1 from pg_advisory_xact_lock(hashtextextended('wuehlmaus.quellen', 0))")
                    .query(Integer.class)
                    .single();
            legeFesteAn(); // Ihre Namen sind vergeben.
            Ablagepfad ziel = gewaehlt == null ? neuerEingangsordner(gueltig) : gewaehlt;
            if (gewaehlt != null
                    && verzeichnis.ordner(art).stream().anyMatch(andere -> ueberschneidet(andere.pfad(), gewaehlt))) {
                throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("quellen.fehler.ueberschneidung"));
            }
            UUID id = jdbc.sql("""
                            insert into quelle (art, name, pfad, besitz, person_id, erfasst_am)
                            values (:art, :name, :pfad, :besitz, cast(:person as uuid),
                                    case when :art = 'eingangsordner' then now() end)
                            returning id
                            """)
                    .param("art", Quellenverzeichnis.gespeichert(art))
                    .param("name", gueltig)
                    .param("pfad", ziel.wert())
                    .param("besitz", gespeichert(besitz))
                    .param("person", person(besitz, person))
                    .query(UUID.class)
                    .single();
            verzeichnis.vermerke(ich, "quelle_angelegt", id, null, stand(id));
            return id;
        });
    }

    /**
     * Gilt für Dokumente, die danach ankommen. Der Ordner bleibt derselbe, auch bei einem neuen Namen. Eingang und
     * Bestand behalten Namen und Besitz.
     */
    @PreAuthorize(NUR_VERWALTER)
    public void aendere(UUID ich, UUID id, @Nullable String name, @Nullable Besitz besitz, @Nullable UUID person) {
        String gueltig = gueltig(name);
        mitEindeutigemNamen(() -> {
            String art = jdbc.sql("select art from quelle where id = ? for update")
                    .param(id)
                    .query(String.class)
                    .optional()
                    .orElseThrow(NichtGefunden::new);
            if (!art.equals("ordner") && !art.equals("eingangsordner")) {
                throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("quellen.fehler.fest"));
            }
            String vorher = stand(id);
            jdbc.sql("""
                            update quelle set name = :name, besitz = :besitz, person_id = cast(:person as uuid)
                             where id = :id
                            """)
                    .param("name", gueltig)
                    .param("besitz", gespeichert(besitz))
                    .param("person", person(besitz, person))
                    .param("id", id)
                    .update();
            String nachher = stand(id);
            if (!nachher.equals(vorher)) {
                verzeichnis.vermerke(ich, "quelle_geaendert", id, vorher, nachher);
            }
            return id;
        });
    }

    /**
     * Abgeschaltet bleibt jede Datei liegen. Was schon eingelesen ist, bleibt erhalten. Ein Postfach schaltet, wem es
     * gehört, alles andere der Verwalter.
     */
    public void schalte(UUID ich, UUID id, boolean aktiv) {
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            if (!verzeichnis.darfSchalten(ich, id)) {
                throw new AccessDeniedException("Das darf nur der Verwalter");
            }
            verzeichnis.schalte(ich, id, aktiv);
            return null;
        }));
    }

    /** Diese gibt es schon, bevor dort zum ersten Mal etwas ankommt. */
    private void legeFesteAn() {
        aufnahme.eingangsquelle();
        aufnahme.hochladequelle();
        aufnahme.bestandsquelle();
    }

    /** Gibt es den Ordner schon, ohne eine Quelle zu sein, wird er eine. */
    private Ablagepfad neuerEingangsordner(String name) {
        List<String> vergeben = verzeichnis.ordner(Quellenart.EINGANGSORDNER).stream()
                .map(Ordner::pfad)
                .map(pfad -> pfad.wert().substring(pfad.wert().lastIndexOf('/') + 1))
                .toList();
        return Ordnerschema.EINGANG.mit(Namen.ordner(name, vergeben));
    }

    private static boolean ueberschneidet(Ablagepfad einer, Ablagepfad anderer) {
        return liegtIn(einer, anderer) || liegtIn(anderer, einer);
    }

    private static boolean liegtIn(Ablagepfad innen, Ablagepfad aussen) {
        return aussen.istWurzel() || (innen.wert() + "/").startsWith(aussen.wert() + "/");
    }

    private String stand(UUID id) {
        return jdbc.sql("""
                        select jsonb_strip_nulls(jsonb_build_object(
                                 'name', name, 'ordner', pfad, 'besitz', besitz, 'person', person_id))::text
                          from quelle where id = ?
                        """).param(id).query(String.class).single();
    }

    private @Nullable UUID person(@Nullable Besitz besitz, @Nullable UUID person) {
        if (besitz != Besitz.PERSON) {
            return null;
        }
        if (person == null) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("quellen.fehler.personFehlt"));
        }
        return jdbc.sql("select id from person where id = ? and aktiv")
                .param(person)
                .query(UUID.class)
                .optional()
                .orElseThrow(NichtGefunden::new);
    }

    private static String gespeichert(@Nullable Besitz besitz) {
        return (besitz == null ? Besitz.INHALT : besitz).name().toLowerCase(Locale.ROOT);
    }

    private static String gueltig(@Nullable String name) {
        String ergebnis = name == null ? "" : name.strip();
        if (ergebnis.isEmpty()
                || ergebnis.length() > NAME_HOECHSTENS
                || ergebnis.chars().anyMatch(Character::isISOControl)) {
            throw new Abgelehnt(
                    HttpStatus.BAD_REQUEST, Text.von("quellen.fehler.nameLaenge", "hoechstens", NAME_HOECHSTENS));
        }
        return ergebnis;
    }

    private static Ablagepfad pfad(@Nullable String pfad) {
        try {
            return new Ablagepfad(pfad == null ? "" : pfad);
        } catch (IllegalArgumentException e) {
            throw new NichtGefunden();
        }
    }

    /** In einem eigenen Thread, denn ein hängender Zugriff lässt sich nicht abbrechen. */
    private static <T> T mitGeduld(Callable<T> zugriff) {
        FutureTask<T> aufgabe = new FutureTask<>(zugriff);
        Thread.ofPlatform().daemon().name("ordnerwahl").start(aufgabe);
        try {
            return aufgabe.get(SEKUNDEN, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            throw new Abgelehnt(HttpStatus.SERVICE_UNAVAILABLE, Text.von("quellen.problem.antwortetNicht"));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Abgelehnt(HttpStatus.SERVICE_UNAVAILABLE, Text.von("quellen.problem.antwortetNicht"));
        } catch (ExecutionException e) {
            if (e.getCause() instanceof IOException || e.getCause() instanceof IllegalArgumentException) {
                throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("quellen.problem.nichtLesbar"));
            }
            throw new IllegalStateException(e.getCause());
        }
    }

    private UUID mitEindeutigemNamen(Supplier<UUID> arbeit) {
        try {
            return Zugriff.alsDienst(() -> transaktion.execute(status -> arbeit.get()));
        } catch (DuplicateKeyException e) {
            throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("quellen.fehler.nameVergeben"));
        }
    }

    private static @Nullable Instant zeitpunkt(ResultSet satz, String spalte) throws SQLException {
        OffsetDateTime zeit = satz.getObject(spalte, OffsetDateTime.class);
        return zeit == null ? null : zeit.toInstant();
    }
}
