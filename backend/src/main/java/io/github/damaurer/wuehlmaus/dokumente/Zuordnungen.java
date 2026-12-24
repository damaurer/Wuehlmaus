package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.dokumente.Protokoll.Aenderung;
import io.github.damaurer.wuehlmaus.dokumente.Verlaufsarten.Entscheidung;
import java.sql.Types;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Ordnet Dokumente einem Ordner zu. Nur mit {@code Zugriff.alsDienst}.
 *
 * <p>Ziele gibt es nur als Person und vorhandene Kategorie. Einen Pfad oder einen neuen Namen für einen
 * Ordner nimmt diese Klasse nicht an, woher der Vorschlag auch kommt.
 */
@Component
public class Zuordnungen {

    /** @param besitzer {@code null}, wenn es allen gemeinsam gehört */
    public record Ziel(@Nullable UUID besitzer, UUID kategorie) {}

    /** Was für das Ziel sprach oder daran zweifeln lässt. */
    public enum Grundart {
        /** Diese Worte stehen im Dokument */
        TEXTSTELLE,
        /** Es nennt nur diese Person aus dem Haushalt */
        NENNT_PERSON,
        /** Es richtet sich an mehrere aus dem Haushalt zusammen */
        AN_MEHRERE,
        /** So liegen ähnliche Dokumente, die ein Mensch bestätigt hat */
        AEHNLICHE,
        /** Eine Regel zu diesem Absender verlangt es, siehe {@link Regeln} */
        REGEL,
        /** Zur Wahl stand auch ein Ordner, den alle sehen */
        LIEBER_BESCHRAENKT,
        LLM_UNSICHER,
        /** Vom LLM kam nichts Brauchbares */
        OHNE_LLM,
        /** Das LLM nannte eine Person, die im Dokument nicht vorkommt */
        PERSON_FEHLT,
        /** Das Datum fehlt oder steht so nicht im Dokument */
        DATUM_UNKLAR,
        /** Welches Jahr eine Steuerunterlage betrifft, steht nicht fest */
        JAHR_UNKLAR,
        /** Ein Teil des Texts wendet sich an eine KI. Er blieb unbeachtet */
        ANWEISUNG
    }

    /** @param text nur etwas aus dem Dokument selbst oder ein Name aus dem Haushalt */
    public record Grund(Grundart art, @Nullable String text) {}

    /**
     * @param art Name einer vorhandenen Art
     * @param datum das im Dokument steht
     * @param betroffenesJahr um das es darin geht, zählt nur bei Steuern
     * @param titel fehlt, wenn der bisherige bleiben soll
     * @param alternativen wohin es auch gehören könnte, das Wahrscheinlichste zuerst
     * @param teilweiseGelesen der Vorschlag beruht nicht auf dem ganzen Text
     */
    public record Vorschlag(
            @Nullable String art,
            @Nullable String absender,
            @Nullable LocalDate datum,
            @Nullable Integer betroffenesJahr,
            @Nullable String titel,
            Ziel ziel,
            List<Ziel> alternativen,
            boolean unsicher,
            boolean teilweiseGelesen,
            List<Grund> gruende) {}

    /** So lange kann man sich umentscheiden, danach gilt ein Vorschlag als angenommen. */
    static final Duration FRIST = Duration.ofDays(7);

    private record Stand(@Nullable UUID kategorieId, boolean ergaenzt, boolean titelVonHand) {}

    static final String RECHTSFORM =
            "[ ,]+(gmbh( & co\\.? kg)?|mbh|ag|kg|kgaa|ohg|gbr|ug|se|eg|e\\. ?k\\.?|e\\. ?v\\.?|a\\. ?g\\.?)$";

    /** Findet einen bekannten Absender, mit den Parametern {@code name} und {@code form}. */
    static final String ABSENDER = """
            select id from absender
             where regexp_replace(lower(name), :form, '') = regexp_replace(lower(:name), :form, '')
             order by id limit 1
            """;

    private final JdbcClient jdbc;
    private final Ordnerschema schema;
    private final JsonMapper json;
    private final Archivierung archivierung;
    private final Clock uhr;
    private final Protokoll protokoll;

    Zuordnungen(
            JdbcClient jdbc,
            Ordnerschema schema,
            JsonMapper json,
            Archivierung archivierung,
            Clock uhr,
            Protokoll protokoll) {
        this.protokoll = protokoll;
        this.uhr = uhr;
        this.jdbc = jdbc;
        this.schema = schema;
        this.json = json;
        this.archivierung = archivierung;
    }

    /** Welche Arten von Dokumenten es gibt, etwa Rechnung oder Vertrag. */
    public List<String> arten() {
        return jdbc.sql("select name from dokumenttyp order by id")
                .query(String.class)
                .list();
    }

    /**
     * Ob ein Vorschlag noch etwas beiträgt. Hat ein Mensch den Ordner gewählt, bevor es einen gab, fehlen noch
     * Titel, Absender und Datum.
     */
    public boolean brauchtVorschlag(UUID dokument) {
        return !entschieden(dokument)
                || jdbc.sql("select not exists (select from zuordnung where dokument_id = ? and not von_hand)")
                        .param(dokument)
                        .query(Boolean.class)
                        .single();
    }

    /** Ob ein Mensch schon entschieden hat, wohin es gehört. Dann bleibt es dabei. */
    private boolean entschieden(UUID dokument) {
        return jdbc.sql("""
                        select exists (select from zuordnung
                                        where dokument_id = ? and zustand in ('bestaetigt', 'geaendert'))
                        """).param(dokument).query(Boolean.class).single();
    }

    /**
     * Wirkt sofort, die Datei folgt kurz danach (siehe {@link Archivierung}). Was ein Mensch angegeben hat,
     * bleibt: Titel, Kategorie und ein bestätigter oder gewählter Ordner.
     *
     * <p>Kommt neben dem Ziel auch eine Alternative infrage und nur deren Ordner ist beschränkt, geht das
     * Dokument dorthin. Zu Unrecht verborgen lässt es sich verschieben, zu Unrecht gezeigt ist es gesehen.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void ordneZu(UUID dokument, Vorschlag vorschlag) {
        Stand vorher = stand(dokument, "").orElse(null);
        if (vorher == null || !brauchtVorschlag(dokument)) {
            return;
        }
        if (entschieden(dokument)) {
            speichereAngaben(dokument, vorschlag);
            protokoll.schreibe(new Aenderung(
                    null, Verlaufsarten.NACHGETRAGEN, dokument, null, null, new Verlaufsarten.Nichts(), null));
            archivierung.veranlasse(dokument);
            return;
        }
        List<Ziel> moeglich = new ArrayList<>();
        moeglich.add(vonHand(vorher, vorschlag.ziel()));
        vorschlag.alternativen().stream()
                .map(ziel -> vonHand(vorher, ziel))
                .filter(ziel -> !moeglich.contains(ziel))
                .distinct()
                .forEach(moeglich::add);
        Ziel naechstliegend = moeglich.getFirst();
        Ziel ziel = beschraenkt(naechstliegend, vorschlag)
                ? naechstliegend
                : moeglich.stream()
                        .filter(moegliches -> beschraenkt(moegliches, vorschlag))
                        .findFirst()
                        .orElse(naechstliegend);
        boolean ausgewichen = !ziel.equals(naechstliegend);
        List<Grund> gruende = new ArrayList<>(vorschlag.gruende());
        if (ausgewichen) {
            gruende.add(new Grund(Grundart.LIEBER_BESCHRAENKT, null));
        }
        moeglich.remove(ziel);

        // Erst der Ordner, dann das Dokument, sonst können sich zwei Vorgänge gegenseitig blockieren.
        Integer jahr = jahr(ziel, vorschlag);
        UUID ordner = schema.ordner(ziel.besitzer(), ziel.kategorie(), jahr);
        if (!stand(dokument, " for no key update").equals(Optional.of(vorher)) || entschieden(dokument)) {
            throw new IllegalStateException("Jemand hat das Dokument gerade geändert");
        }
        speichereAngaben(dokument, vorschlag);
        speichereOrt(
                null,
                dokument,
                ordner,
                ziel.besitzer() == null ? List.of() : List.of(ziel.besitzer()),
                ziel.besitzer() == null,
                ziel.kategorie(),
                jahr);
        ersetze(dokument);
        UUID zuordnung = jdbc.sql("""
                        insert into zuordnung (dokument_id, ordner_id, zustand, unsicher, teilweise_gelesen, gruende,
                                               frist_bis)
                        values (:dokument, :ordner, 'vorgeschlagen', :unsicher, :teilweise, :gruende::jsonb, :frist)
                        returning id
                        """)
                .param("dokument", dokument)
                .param("ordner", ordner)
                .param("unsicher", vorschlag.unsicher() || ausgewichen)
                .param("teilweise", vorschlag.teilweiseGelesen())
                .param("gruende", json.writeValueAsString(gruende))
                .param("frist", OffsetDateTime.now(uhr).plus(FRIST))
                .query(UUID.class)
                .single();
        protokoll.schreibe(new Aenderung(
                null,
                Verlaufsarten.EINGEORDNET,
                dokument,
                zuordnung,
                null,
                new Entscheidung(ordner, "vorgeschlagen"),
                null));
        for (int i = 0; i < moeglich.size(); i++) {
            jdbc.sql("insert into zuordnung_alternative values (?, ?, cast(? as uuid), ?)")
                    .params(
                            zuordnung,
                            i + 1,
                            moeglich.get(i).besitzer(),
                            moeglich.get(i).kategorie())
                    .update();
        }
        archivierung.veranlasse(dokument);
    }

    private void speichereAngaben(UUID dokument, Vorschlag vorschlag) {
        jdbc.sql("""
                        update dokument
                           set datum = :datum, absender_id = cast(:absender as uuid),
                               dokumenttyp_id = (select id from dokumenttyp where lower(name) = lower(:art)),
                               titel = case when titel_von_hand then titel else coalesce(:titel, titel) end
                         where id = :dokument
                        """)
                .param("datum", vorschlag.datum(), Types.DATE)
                .param("absender", vorschlag.absender() == null ? null : absender(vorschlag.absender()))
                .param("art", vorschlag.art(), Types.VARCHAR)
                .param("titel", vorschlag.titel(), Types.VARCHAR)
                .param("dokument", dokument)
                .update();
    }

    /**
     * Wem es gehört und wo es liegt. Den Ordner muss es schon geben. Wen es bisher nicht betraf, der erfährt beim
     * nächsten Öffnen der App davon.
     *
     * @param ich wer das entscheidet, {@code null}, wenn es von selbst geschieht
     */
    void speichereOrt(
            @Nullable UUID ich,
            UUID dokument,
            UUID ordner,
            List<UUID> besitzer,
            boolean gemeinsam,
            @Nullable UUID kategorie,
            @Nullable Integer jahr) {
        jdbc.sql("""
                        insert into dokument_neu (dokument_id, person_id)
                        select d.id, p.id from dokument d cross join person p
                         where d.id = :dokument and (:gemeinsam or p.id = any (:besitzer))
                           and p.id is distinct from cast(:ich as uuid)
                           and not d.gemeinsam
                           and not (d.ordner_id is null and d.eingeliefert_von is not distinct from p.id)
                           and not exists (select from dokument_besitzer b
                                            where b.dokument_id = d.id and b.person_id = p.id)
                        on conflict do nothing
                        """)
                .param("dokument", dokument)
                .param("gemeinsam", gemeinsam)
                .param("besitzer", besitzer.toArray(UUID[]::new))
                .param("ich", ich)
                .update();
        // Wer selbst entscheidet, kennt es schon.
        jdbc.sql("delete from dokument_neu where dokument_id = ? and person_id = cast(? as uuid)")
                .params(dokument, ich)
                .update();
        jdbc.sql("delete from dokument_besitzer where dokument_id = ?")
                .param(dokument)
                .update();
        for (UUID person : besitzer) {
            jdbc.sql("insert into dokument_besitzer values (?, ?)")
                    .params(dokument, person)
                    .update();
        }
        jdbc.sql("""
                        update dokument set ordner_id = :ordner, gemeinsam = :gemeinsam,
                               kategorie_id = cast(:kategorie as uuid), jahr = :jahr
                         where id = :dokument
                        """)
                .param("ordner", ordner)
                .param("gemeinsam", gemeinsam)
                .param("kategorie", kategorie)
                .param("jahr", jahr, Types.SMALLINT)
                .param("dokument", dokument)
                .update();
    }

    /** Die bisherige Zuordnung bleibt als Verlauf stehen. */
    void ersetze(UUID dokument) {
        jdbc.sql("update zuordnung set zustand = 'ersetzt' where dokument_id = ? and zustand <> 'ersetzt'")
                .param(dokument)
                .update();
    }

    /** Eine von Hand angegebene Kategorie gilt weiter. */
    private static Ziel vonHand(Stand stand, Ziel ziel) {
        return stand.ergaenzt() && stand.kategorieId() != null ? new Ziel(ziel.besitzer(), stand.kategorieId()) : ziel;
    }

    private @Nullable Integer jahr(Ziel ziel, Vorschlag vorschlag) {
        return schema.jahr(ziel.kategorie(), vorschlag.datum(), vorschlag.betroffenesJahr())
                .orElse(null);
    }

    private boolean beschraenkt(Ziel ziel, Vorschlag vorschlag) {
        return schema.beschraenkt(ziel.besitzer(), ziel.kategorie(), jahr(ziel, vorschlag));
    }

    private Optional<Stand> stand(UUID dokument, String sperre) {
        return jdbc.sql("""
                        select kategorie_id, ergaenzt_am is not null as ergaenzt, titel_von_hand
                          from dokument where id = ?
                        """ + sperre).param(dokument).query(Stand.class).optional();
    }

    /** Derselbe Absender steht oft einmal mit und einmal ohne Rechtsform da. Es bleibt beim ersten Namen. */
    private UUID absender(String name) {
        return jdbc.sql(ABSENDER)
                .param("form", RECHTSFORM)
                .param("name", name)
                .query(UUID.class)
                .optional()
                .orElseGet(() -> jdbc.sql("""
                                insert into absender (name) values (?)
                                on conflict (lower(name)) do update set name = absender.name returning id
                                """).param(name).query(UUID.class).single());
    }
}
