package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.dokumente.Protokoll.Aenderung;
import io.github.damaurer.wuehlmaus.dokumente.Verlaufsarten.Entscheidung;
import java.sql.Types;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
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
        /** Alles aus dieser Quelle gehört derselben Person oder allen gemeinsam */
        QUELLE,
        /** Zur Wahl stand auch ein Ordner, den alle sehen */
        LIEBER_BESCHRAENKT,
        LLM_UNSICHER,
        /** Das Ersatzmodell hat eingeordnet, das eingestellte LLM noch nicht nachgesehen */
        ERSATZMODELL,
        /** Das LLM hat nachgeprüft und hält die erste Alternative für richtig */
        ANDERS_NACHGEPRUEFT,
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

    /** @param text nur etwas aus dem Dokument selbst, ein Name aus dem Haushalt oder der einer Quelle. Bei einem Postfach fehlt er */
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

    /**
     * Wem alles aus einer Quelle gehört, egal was darin steht.
     *
     * @param quelle fehlt bei einem Postfach, denn die Adresse geht nur dessen Besitzer etwas an
     * @param person {@code null}, wenn es allen gemeinsam gehört
     */
    public record Quellenbesitz(
            @Nullable String quelle, @Nullable UUID person) {}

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

    /** Leer, wenn der Inhalt entscheidet. Kam ein Dokument auf mehreren Wegen, zählt der erste. */
    public Optional<Quellenbesitz> quellenbesitz(UUID dokument) {
        return jdbc.sql("""
                        select quelle, person from (
                          select case when q.art <> 'postfach' then q.name end as quelle, q.person_id as person, q.besitz
                            from herkunft h join quelle q on q.id = h.quelle_id
                           where h.dokument_id = ? order by h.eingegangen_am, h.id limit 1)
                         where besitz <> 'inhalt'
                        """).param(dokument).query(Quellenbesitz.class).optional();
    }

    /**
     * Ob ein Vorschlag noch etwas beiträgt. Hat ein Mensch den Ordner gewählt, bevor es einen gab, fehlen noch
     * Titel, Absender und Datum.
     */
    public boolean brauchtVorschlag(UUID dokument) {
        return !entschieden(dokument) || ohneVorschlag(dokument);
    }

    /**
     * Ob das eingestellte LLM noch nachsehen soll: Das Ersatzmodell hat eingeordnet und niemand entschieden, oder es
     * gibt noch gar keinen Vorschlag.
     */
    public boolean brauchtNachpruefung(UUID dokument) {
        return vorlaeufige(dokument).isPresent() || ohneVorschlag(dokument);
    }

    private boolean ohneVorschlag(UUID dokument) {
        return jdbc.sql("select not exists (select from zuordnung where dokument_id = ? and not von_hand)")
                .param(dokument)
                .query(Boolean.class)
                .single();
    }

    /** Die geltende Einordnung, wenn sie vom Ersatzmodell stammt und kein Mensch entschieden hat. */
    private Optional<UUID> vorlaeufige(UUID dokument) {
        return jdbc.sql("""
                        select id from zuordnung
                         where dokument_id = ? and ersatzmodell and zustand in ('vorgeschlagen', 'automatisch')
                        """).param(dokument).query(UUID.class).optional();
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
        ordneZu(dokument, vorschlag, false);
    }

    /** Wie {@link #ordneZu}, vom Ersatzmodell. Das gilt immer als unsicher, bis das LLM es nachgeprüft hat. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void ordneVorlaeufigZu(UUID dokument, Vorschlag vorschlag) {
        ordneZu(dokument, vorschlag, true);
    }

    /** Wohin es soll und was sonst möglich wäre, das Wahrscheinlichste zuerst. */
    private record Wahl(Ziel ziel, List<Ziel> sonst, boolean ausgewichen) {}

    private Wahl waehle(Stand stand, Vorschlag vorschlag) {
        List<Ziel> moeglich = new ArrayList<>();
        moeglich.add(vonHand(stand, vorschlag.ziel()));
        vorschlag.alternativen().stream()
                .map(ziel -> vonHand(stand, ziel))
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
        moeglich.remove(ziel);
        return new Wahl(ziel, moeglich, !ziel.equals(naechstliegend));
    }

    private void ordneZu(UUID dokument, Vorschlag vorschlag, boolean ersatzmodell) {
        Stand vorher = stand(dokument, "").orElse(null);
        if (vorher == null || !brauchtVorschlag(dokument)) {
            return;
        }
        if (entschieden(dokument)) {
            speichereAngaben(dokument, vorschlag, false);
            protokoll.schreibe(new Aenderung(
                    null, Verlaufsarten.NACHGETRAGEN, dokument, null, null, new Verlaufsarten.Nichts(), null));
            archivierung.veranlasse(dokument);
            return;
        }
        Wahl wahl = waehle(vorher, vorschlag);
        Ziel ziel = wahl.ziel();
        List<Grund> gruende = gruende(vorschlag, wahl);
        if (ersatzmodell) {
            gruende.add(new Grund(Grundart.ERSATZMODELL, null));
        }

        // Erst der Ordner, dann das Dokument, sonst können sich zwei Vorgänge gegenseitig blockieren.
        Integer jahr = jahr(ziel, vorschlag);
        UUID ordner = schema.ordner(ziel.besitzer(), ziel.kategorie(), jahr);
        if (!stand(dokument, " for no key update").equals(Optional.of(vorher)) || entschieden(dokument)) {
            throw new IllegalStateException("Jemand hat das Dokument gerade geändert");
        }
        speichereAngaben(dokument, vorschlag, false);
        speichereOrt(
                null,
                dokument,
                ordner,
                ziel.besitzer() == null ? List.of() : List.of(ziel.besitzer()),
                ziel.besitzer() == null,
                ziel.kategorie(),
                jahr);
        ersetze(dokument);
        UUID zuordnung = schlageVor(
                dokument,
                ordner,
                vorschlag.unsicher() || wahl.ausgewichen() || ersatzmodell,
                vorschlag.teilweiseGelesen(),
                gruende,
                ersatzmodell);
        protokoll.schreibe(new Aenderung(
                null,
                Verlaufsarten.EINGEORDNET,
                dokument,
                zuordnung,
                null,
                new Entscheidung(ordner, "vorgeschlagen"),
                null));
        speichereAlternativen(
                zuordnung,
                wahl.sonst().stream().map(sonst -> new Ort(sonst, null)).toList());
        archivierung.veranlasse(dokument);
    }

    /**
     * Vergleicht eine Einordnung des Ersatzmodells mit der Meinung des eingestellten LLM. Titel, Absender, Datum und
     * Art übernimmt es, soweit das LLM sie findet, aber keine Datei zieht deshalb um. Hält es einen anderen Ordner für richtig, entsteht ein
     * neuer Vorschlag mit neuer Frist: Das Dokument bleibt, wo es ist, und der andere Ordner steht als erste
     * Alternative dabei. Dorthin kommt es nur, wenn ein Mensch das will.
     *
     * <p>Gibt es noch gar keinen Vorschlag, ist es dasselbe wie {@link #ordneZu}.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void pruefeNach(UUID dokument, Vorschlag vorschlag) {
        if (ohneVorschlag(dokument)) {
            ordneZu(dokument, vorschlag);
            return;
        }
        Stand stand = stand(dokument, " for no key update").orElse(null);
        UUID bisherige = vorlaeufige(dokument).orElse(null);
        if (stand == null || bisherige == null) {
            return; // Inzwischen hat jemand entschieden.
        }
        Wahl wahl = waehle(stand, vorschlag);
        List<Grund> gruende = gruende(vorschlag, wahl);
        boolean unsicher = vorschlag.unsicher() || wahl.ausgewichen();
        Ort jetzt = ort(dokument);
        Ort besser = new Ort(wahl.ziel(), jahr(wahl.ziel(), vorschlag));
        List<Ort> sonst = wahl.sonst().stream()
                .map(ziel -> new Ort(ziel, jahr(ziel, vorschlag)))
                .filter(ort -> !ort.ziel().equals(jetzt.ziel()))
                .toList();
        // Mit der Art können sich auch die Verantwortlichen ändern.
        Set<UUID> kannten = verantwortliche(dokument);
        speichereAngaben(dokument, vorschlag, true);
        meldeNeuen(null, dokument, kannten);
        UUID zuordnung = bisherige;
        // Findet das LLM kein Jahr, ist das kein Grund, das vorhandene anzuzweifeln.
        if (besser.equals(jetzt) || besser.ziel().equals(jetzt.ziel()) && besser.jahr() == null) {
            jdbc.sql("""
                            update zuordnung set ersatzmodell = false, unsicher = :unsicher,
                                   teilweise_gelesen = :teilweise, gruende = :gruende::jsonb
                             where id = :id
                            """)
                    .param("unsicher", unsicher)
                    .param("teilweise", vorschlag.teilweiseGelesen())
                    .param("gruende", json.writeValueAsString(gruende))
                    .param("id", bisherige)
                    .update();
            jdbc.sql("delete from zuordnung_alternative where zuordnung_id = ?")
                    .param(bisherige)
                    .update();
            speichereAlternativen(bisherige, sonst);
        } else {
            gruende.addFirst(new Grund(Grundart.ANDERS_NACHGEPRUEFT, null));
            UUID ordner = jdbc.sql("select ordner_id from zuordnung where id = ?")
                    .param(bisherige)
                    .query(UUID.class)
                    .single();
            ersetze(dokument);
            zuordnung = schlageVor(dokument, ordner, true, vorschlag.teilweiseGelesen(), gruende, false);
            List<Ort> alternativen = new ArrayList<>(sonst);
            alternativen.addFirst(besser);
            speichereAlternativen(zuordnung, alternativen);
        }
        protokoll.schreibe(new Aenderung(
                null, Verlaufsarten.NACHGEPRUEFT, dokument, zuordnung, null, new Verlaufsarten.Nichts(), null));
    }

    private static List<Grund> gruende(Vorschlag vorschlag, Wahl wahl) {
        List<Grund> gruende = new ArrayList<>(vorschlag.gruende());
        if (wahl.ausgewichen()) {
            gruende.add(new Grund(Grundart.LIEBER_BESCHRAENKT, null));
        }
        return gruende;
    }

    /** @param jahr fehlt, wenn es sich erst beim Verschieben ergibt oder die Kategorie keines hat */
    private record Ort(Ziel ziel, @Nullable Integer jahr) {}

    /** Wo es jetzt liegt. Von selbst bekommt ein Dokument höchstens einen Besitzer. */
    private Ort ort(UUID dokument) {
        return jdbc.sql("""
                        select (select b.person_id from dokument_besitzer b where b.dokument_id = d.id limit 1) as besitzer,
                               kategorie_id, jahr
                          from dokument d where id = ?
                        """)
                .param(dokument)
                .query((satz, nr) -> new Ort(
                        new Ziel(satz.getObject("besitzer", UUID.class), satz.getObject("kategorie_id", UUID.class)),
                        satz.getObject("jahr", Integer.class)))
                .single();
    }

    private UUID schlageVor(
            UUID dokument,
            UUID ordner,
            boolean unsicher,
            boolean teilweiseGelesen,
            List<Grund> gruende,
            boolean ersatzmodell) {
        return jdbc.sql("""
                        insert into zuordnung (dokument_id, ordner_id, zustand, unsicher, teilweise_gelesen, gruende,
                                               frist_bis, ersatzmodell)
                        values (:dokument, :ordner, 'vorgeschlagen', :unsicher, :teilweise, :gruende::jsonb, :frist,
                                :ersatzmodell)
                        returning id
                        """)
                .param("dokument", dokument)
                .param("ordner", ordner)
                .param("unsicher", unsicher)
                .param("teilweise", teilweiseGelesen)
                .param("gruende", json.writeValueAsString(gruende))
                .param("frist", OffsetDateTime.now(uhr).plus(FRIST))
                .param("ersatzmodell", ersatzmodell)
                .query(UUID.class)
                .single();
    }

    private void speichereAlternativen(UUID zuordnung, List<Ort> alternativen) {
        for (int i = 0; i < alternativen.size(); i++) {
            Ort ort = alternativen.get(i);
            jdbc.sql("""
                            insert into zuordnung_alternative (zuordnung_id, nr, person_id, kategorie_id, jahr)
                            values (?, ?, cast(? as uuid), ?, cast(? as int))
                            """)
                    .params(zuordnung, i + 1, ort.ziel().besitzer(), ort.ziel().kategorie(), ort.jahr())
                    .update();
        }
    }

    /** @param ergaenzend was im Vorschlag fehlt, bleibt wie bisher */
    private void speichereAngaben(UUID dokument, Vorschlag vorschlag, boolean ergaenzend) {
        jdbc.sql("""
                        update dokument
                           set datum = coalesce(:datum, case when :ergaenzend then datum end),
                               absender_id = coalesce(cast(:absender as uuid), case when :ergaenzend then absender_id end),
                               dokumenttyp_id = coalesce(
                                   (select id from dokumenttyp where lower(name) = lower(:art)),
                                   case when :ergaenzend then dokumenttyp_id end),
                               titel = case when titel_von_hand then titel else coalesce(:titel, titel) end
                         where id = :dokument
                        """)
                .param("datum", vorschlag.datum(), Types.DATE)
                .param("absender", vorschlag.absender() == null ? null : absender(vorschlag.absender()))
                .param("art", vorschlag.art(), Types.VARCHAR)
                .param("titel", vorschlag.titel(), Types.VARCHAR)
                .param("ergaenzend", ergaenzend)
                .param("dokument", dokument)
                .update();
    }

    /**
     * Wem es gehört und wo es liegt. Den Ordner muss es schon geben. Um wessen Dokumente es sich bisher nicht handelte
     * und wer sich bisher nicht darum kümmerte, erfährt beim nächsten Öffnen der App davon.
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
        Set<UUID> kannten = verantwortliche(dokument);
        kannten.removeAll(jdbc.sql("""
                        select p.id from dokument d cross join person p
                         where d.id = :dokument and (:gemeinsam or p.id = any (:besitzer))
                           and not d.gemeinsam
                           and not (d.ordner_id is null and d.eingeliefert_von is not distinct from p.id)
                           and not exists (select from dokument_besitzer b
                                            where b.dokument_id = d.id and b.person_id = p.id)
                        """)
                .param("dokument", dokument)
                .param("gemeinsam", gemeinsam)
                .param("besitzer", besitzer.toArray(UUID[]::new))
                .query(UUID.class)
                .list());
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
        meldeNeuen(ich, dokument, kannten);
    }

    /** Wer sich um das Dokument kümmert, so wie es gerade gespeichert ist. */
    private Set<UUID> verantwortliche(UUID dokument) {
        return new HashSet<>(jdbc.sql("select p.id from dokument d cross join person p where d.id = :dokument and "
                        + Verantwortliche.jePerson(Dokumente.SICHTBAR + " and " + Verantwortliche.VERANTWORTLICH))
                .param("dokument", dokument)
                .query(UUID.class)
                .list());
    }

    /**
     * Wer sich jetzt darum kümmert, erfährt davon, jede Person nur einmal. Zu älteren E-Mails gibt es stattdessen eine
     * einzige Meldung, wenn alle gelesen sind, siehe {@link Dokumentaufnahme}.
     *
     * @param ich wer das entscheidet, {@code null}, wenn es von selbst geschieht
     * @param kannten wer keine Meldung mehr braucht
     */
    private void meldeNeuen(@Nullable UUID ich, UUID dokument, Set<UUID> kannten) {
        Set<UUID> neue = verantwortliche(dokument);
        neue.removeAll(kannten);
        neue.remove(ich);
        jdbc.sql("""
                        insert into dokument_neu (dokument_id, person_id, seit)
                        select :dokument, person_id, case when :vonSelbst and exists (
                                 select from dokument_neu n where n.dokument_id = :dokument and n.seit = '-infinity')
                               then '-infinity' else clock_timestamp() end
                          from unnest(:neue) person_id
                        on conflict do nothing
                        """)
                .param("dokument", dokument)
                .param("vonSelbst", ich == null)
                .param("neue", neue.toArray(UUID[]::new))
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
