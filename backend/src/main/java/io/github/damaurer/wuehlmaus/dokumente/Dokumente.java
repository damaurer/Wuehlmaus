package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.ablage.Bestandsordner;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Aehnliche.Aehnliches;
import io.github.damaurer.wuehlmaus.dokumente.Einordnungen.Einordnung;
import io.github.damaurer.wuehlmaus.dokumente.Papieroriginale.Papieroriginal;
import io.github.damaurer.wuehlmaus.dokumente.Protokoll.Aenderung;
import io.github.damaurer.wuehlmaus.dokumente.Verlaufsarten.Ergaenzungsstand;
import io.github.damaurer.wuehlmaus.dokumente.Verlaufsarten.Titelstand;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Liest Dokumente im Namen einer Person und ändert ihre Angaben.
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
    static final String GEHOERT = """
            (cast(:besitzer as uuid) is null or d.gemeinsam
              or (d.ordner_id is null and d.eingeliefert_von = :besitzer)
              or exists (select from dokument_besitzer b where b.dokument_id = d.id and b.person_id = :besitzer))
            """;

    /** Was sich nicht lesen ließ, steht beim Stand des Einlesens, bis jemand die Angaben ergänzt. */
    static final String BRAUCHBAR = "(not d.unlesbar or d.ergaenzt_am is not null)";

    private static final int JE_SEITE = 50;
    private static final int TITEL_HOECHSTENS = 200;
    private static final int KATEGORIE_HOECHSTENS = 60;

    /** Der Ort der Datei. Eigene Ablage vor Bestand, Duplikate zuletzt, wie {@link Originale#zu}. */
    private static final String PFAD = """
            (select f.pfad from datei f where f.dokument_id = d.id and f.vermisst_seit is null and f.fassung_am is null
              order by f.duplikat, f.ablage_id is null, f.id limit 1)
            """;

    /** Auch was in Ordnern darunter liegt. */
    private static final String LIEGT_IN =
            "(cast(:verzeichnis as text) is null or starts_with(" + PFAD + ", cast(:verzeichnis as text) || '/'))";

    /** Was die Person selbst betrifft, egal wessen Dokumente sie gerade ansieht. */
    private static final String NEU = """
            (cast(:neuSeit as timestamptz) is null or exists (
              select from dokument_neu n
               where n.dokument_id = d.id and n.person_id = :ich and n.seit > :neuSeit))
            """;

    /** Alles aus der Tabelle samt Absender, Besitzern und dem Ort der Datei. */
    private static final String SPALTEN = "select d.*, " + PFAD + """
            as pfad,
            (select a.name from absender a where a.id = d.absender_id) as absender,
            (select n.text from notiz n where n.dokument_id = d.id) as notiz,
            array(select p.name from dokument_besitzer b join person p on p.id = b.person_id
                   where b.dokument_id = d.id order by lower(p.name)) as besitzer
            """;

    /**
     * @param nummer bleibt gleich, auch wenn die Datei umzieht
     * @param ordnerId fehlt, solange das Dokument im Eingang liegt
     * @param datum das darin steht. Fehlt, solange es nicht feststeht
     * @param erstelltAm wann es in die Wühlmaus kam
     * @param pfad wo die Datei liegt, vom Ordner der Ablage oder des Bestands aus. Fehlt, wenn sie gerade
     *     nirgends zu finden ist
     * @param absender fehlt, solange keiner feststeht
     * @param besitzer Namen, leer bei gemeinsamen und solange es niemandem zugeordnet ist
     * @param original ob es das Dokument auf Papier gibt und wo
     * @param notiz der ganze Text einer Notiz. Sie hat keine Datei. Fehlt bei allen anderen Dokumenten
     */
    public record Dokument(
            UUID id,
            long nummer,
            String titel,
            @Nullable UUID ordnerId,
            boolean gemeinsam,
            @Nullable LocalDate datum,
            Instant erstelltAm,
            @Nullable String pfad,
            @Nullable String absender,
            List<String> besitzer,
            Papieroriginal original,
            @Nullable String notiz) {

        private Dokument mit(Papieroriginal original) {
            return new Dokument(
                    id,
                    nummer,
                    titel,
                    ordnerId,
                    gemeinsam,
                    datum,
                    erstelltAm,
                    pfad,
                    absender,
                    besitzer,
                    original,
                    notiz);
        }
    }

    /** Auf welchem Weg ein Dokument kam. Steht kleingeschrieben in der Datenbank. */
    public enum Quellenart {
        /** Ein überwachter Ordner, in dem die Dateien liegen bleiben */
        ORDNER,
        /** Der Ordner mit Dokumenten, die es schon vor der Wühlmaus gab */
        BESTAND,
        /** Der Ordner „Eingang“ in der eigenen Ablage */
        EINGANG,
        /** Ein überwachter Ordner unter dem Eingang */
        EINGANGSORDNER,
        /** Ein Postfach, dessen Nachrichten die Wühlmaus selbst abruft */
        POSTFACH,
        /** Aus dem Browser, von einer angemeldeten Person */
        HOCHGELADEN
    }

    /**
     * @param eigene liegt in der eigenen Ablage, sonst dort, wo sie herkommt
     * @param duplikat denselben Inhalt gab es schon, als diese Datei ankam
     * @param vermisstSeit fehlt, solange die Datei an ihrem Platz ist
     * @param quelle Name des überwachten Ordners, in dem sie liegt, sonst fehlt er
     * @param ausgefuellt eine der {@link Fassungen}, nicht das Original
     * @param schreiben nur bei einem Schreiben, das zum Dokument gehört
     */
    public record Dateiort(
            String pfad,
            boolean eigene,
            boolean duplikat,
            long groesse,
            @Nullable Instant vermisstSeit,
            @Nullable String quelle,
            boolean ausgefuellt,
            @Nullable Schreibenart schreiben) {}

    /**
     * @param name wie die Quelle heißt. Bei Bestand, Eingang und Hochgeladenem steht das schon in der Art. Die Adresse eines
     *     Postfachs erfährt nur, wem es gehört
     */
    public record Eingang(Quellenart quelle, @Nullable String name, Instant am) {}

    /**
     * Ein Umzug der Datei in der eigenen Ablage oder zwischen ihr und dem Ordner mit vorhandenen Dokumenten.
     *
     * @param am wann sie umgezogen ist, sonst wann es geplant wurde
     * @param person Name, fehlt, wenn es von selbst geschah
     * @param ruecknehmbar sie lässt sich an den alten Ort zurücklegen
     * @param vonBestand sie lag im Ordner mit vorhandenen Dokumenten, ebenso {@code nachBestand}
     */
    public record Dateiweg(
            UUID id,
            String von,
            String nach,
            Dateibewegungen.Zustand zustand,
            Instant am,
            @Nullable String person,
            boolean ruecknehmbar,
            boolean vonBestand,
            boolean nachBestand) {}

    /**
     * @param art zum Beispiel Rechnung, fehlt, solange keine feststeht
     * @param kategorie fehlt, solange keine feststeht
     * @param ordner Namen der Ordner in der Wühlmaus, der oberste zuerst, leer im Eingang. Die Datei selbst
     *     kann noch woanders liegen
     * @param verantwortlich Namen aller, die sich darum kümmern. Leer, wenn es alle sind, die es sehen
     * @param einordnung fehlt, solange es keine gibt
     * @param unlesbar das Lesen ergab keinen Text
     * @param loeschbar ob die Person es in den Papierkorb legen darf
     * @param dateien alle mit demselben Inhalt, die für {@link Dokument#pfad} maßgebliche zuerst, danach ausgefüllte
     * @param eingaenge der erste zuerst, mehrere, wenn derselbe Inhalt öfter kam
     * @param bewegungen die neueste zuerst
     * @param vermutlichDasselbe andere Dokumente, deren Inhalt fast gleich ist
     */
    public record Einzelheiten(
            Dokument dokument,
            @Nullable String art,
            @Nullable String kategorie,
            List<String> ordner,
            List<String> verantwortlich,
            @Nullable Einordnung einordnung,
            boolean unlesbar,
            boolean loeschbar,
            @Nullable String eingeliefertVon,
            List<Dateiort> dateien,
            List<Eingang> eingaenge,
            List<Dateiweg> bewegungen,
            List<Aehnliches> vermutlichDasselbe) {}

    /** @param gesamt Anzahl über alle Seiten, nur sichtbare */
    public record Dokumentliste(long gesamt, List<Dokument> dokumente) {}

    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;
    private final Kategorien kategorien;
    private final Einordnungen einordnungen;
    private final Archivierung archivierung;
    private final Aehnliche aehnliche;
    private final Protokoll protokoll;
    private final Bestandsordner bestand;
    private final Papieroriginale papieroriginale;
    private final Verantwortliche verantwortliche;

    Dokumente(
            JdbcClient jdbc,
            TransactionTemplate transaktion,
            Kategorien kategorien,
            Einordnungen einordnungen,
            Archivierung archivierung,
            Aehnliche aehnliche,
            Protokoll protokoll,
            Bestandsordner bestand,
            Papieroriginale papieroriginale,
            Verantwortliche verantwortliche) {
        this.verantwortliche = verantwortliche;
        this.papieroriginale = papieroriginale;
        this.bestand = bestand;
        this.protokoll = protokoll;
        this.archivierung = archivierung;
        this.aehnliche = aehnliche;
        this.jdbc = jdbc;
        this.kategorien = kategorien;
        this.einordnungen = einordnungen;
        this.transaktion = transaktion;
    }

    /**
     * Neueste zuerst, ohne die unlesbaren, zu denen noch niemand etwas ergänzt hat.
     *
     * @param verzeichnis nur Dokumente, deren Datei in diesem Ordner oder darunter liegt, {@code null} für alle.
     *     Geschrieben wie der Anfang von {@link Dokument#pfad}, ohne Schrägstrich am Ende
     * @param neuSeit nur Dokumente, die für {@code ich} nach diesem Zeitpunkt dazukamen, {@code null} für alle
     * @param seite beginnt bei 0
     */
    public Dokumentliste liste(
            UUID ich, Vorfilter vorfilter, @Nullable String verzeichnis, @Nullable Instant neuSeit, int seite) {
        String auswahl =
                " from dokument d where " + String.join(" and ", Vorfilter.BEDINGUNG, BRAUCHBAR, LIEGT_IN, NEU);
        OffsetDateTime seit = neuSeit == null ? null : neuSeit.atOffset(ZoneOffset.UTC);
        long gesamt = vorfilter
                .setze(jdbc.sql("select count(*)" + auswahl), ich)
                .param("verzeichnis", verzeichnis)
                .param("neuSeit", seit, Types.TIMESTAMP_WITH_TIMEZONE)
                .query(Long.class)
                .single();
        List<Dokument> dokumente = vorfilter
                .setze(jdbc.sql(SPALTEN + auswahl + " order by d.nummer desc limit :anzahl offset :ab"), ich)
                .param("verzeichnis", verzeichnis)
                .param("neuSeit", seit, Types.TIMESTAMP_WITH_TIMEZONE)
                .param("anzahl", JE_SEITE)
                .param("ab", (long) Math.max(seite, 0) * JE_SEITE)
                .query(Dokumente::lies)
                .list();
        return new Dokumentliste(gesamt, mitOriginalen(dokumente));
    }

    /** Wirft {@link NichtGefunden} auch dann, wenn es das Dokument gibt und die Person es nicht sehen darf. */
    public Dokument finde(UUID ich, long nummer) {
        return mitOriginalen(jdbc.sql(SPALTEN + " from dokument d where d.nummer = :nummer and " + SICHTBAR)
                        .param("ich", ich)
                        .param("nummer", nummer)
                        .query(Dokumente::lies)
                        .list())
                .stream()
                .findFirst()
                .orElseThrow(NichtGefunden::new);
    }

    /** Wie {@link #finde(UUID, long)}, dazu Kategorie, Herkunft und alle Orte der Datei. */
    public Einzelheiten einzelheiten(UUID ich, long nummer) {
        Dokument dokument = finde(ich, nummer);
        // Vor den Dateien: Endet dazwischen ein Umzug, gilt er hier noch als geplant, und die Oberfläche lädt neu.
        // Umgekehrt stünde die Datei am alten Ort, obwohl der Umzug fertig ist, und dabei bliebe es.
        List<Dateiweg> bewegungen = bewegungen(ich, dokument.id());
        String eingeliefertVon = jdbc.sql(
                        "select p.name from dokument d join person p on p.id = d.eingeliefert_von where d.id = ?")
                .param(dokument.id())
                .query(String.class)
                .optional()
                .orElse(null);
        List<Dateiort> dateien = jdbc.sql("""
                        select f.pfad, f.ablage_id is not null as eigene, f.duplikat, f.groesse, f.vermisst_seit,
                               case when q.art = 'ordner' then q.name end as quelle,
                               f.fassung_am is not null as ausgefuellt, f.schreiben
                          from datei f left join quelle q on q.id = f.quelle_id
                         where f.dokument_id = ? and f.versandkarte_id is null
                         order by ausgefuellt, f.vermisst_seit is not null, f.duplikat, f.ablage_id is null, f.id
                        """)
                .param(dokument.id())
                .query((satz, zeile) -> new Dateiort(
                        satz.getString("pfad"),
                        satz.getBoolean("eigene"),
                        satz.getBoolean("duplikat"),
                        satz.getLong("groesse"),
                        zeitpunkt(satz, "vermisst_seit"),
                        satz.getString("quelle"),
                        satz.getBoolean("ausgefuellt"),
                        Schreibenart.aus(satz.getString("schreiben"))))
                .list();
        List<Eingang> eingaenge = jdbc.sql("""
                        select q.art, case when q.art <> 'postfach' or q.person_id = ? then q.name end as name,
                               h.eingegangen_am
                          from herkunft h join quelle q on q.id = h.quelle_id
                         where h.dokument_id = ? order by h.eingegangen_am, h.id
                        """)
                .params(ich, dokument.id())
                .query((satz, zeile) -> new Eingang(
                        Quellenart.valueOf(satz.getString("art").toUpperCase(Locale.ROOT)),
                        satz.getString("name"),
                        zeitpunkt(satz, "eingegangen_am")))
                .list();
        String kategorie = jdbc.sql(
                        "select k.name from dokument d join kategorie k on k.id = d.kategorie_id where d.id = ?")
                .param(dokument.id())
                .query(String.class)
                .optional()
                .orElse(null);
        boolean unlesbar = jdbc.sql("select unlesbar from dokument where id = ?")
                .param(dokument.id())
                .query(Boolean.class)
                .single();
        String art = jdbc.sql(
                        "select t.name from dokument d join dokumenttyp t on t.id = d.dokumenttyp_id where d.id = ?")
                .param(dokument.id())
                .query(String.class)
                .optional()
                .orElse(null);
        return new Einzelheiten(
                dokument,
                art,
                kategorie,
                ordner(dokument.id()),
                verantwortliche.fuer(dokument.id()),
                einordnungen.zu(List.of(dokument.id())).get(dokument.id()),
                unlesbar,
                darfLoeschen(ich, dokument.id()),
                eingeliefertVon,
                dateien,
                eingaenge,
                bewegungen,
                aehnliche.zu(ich, dokument.id()));
    }

    /** Setzt voraus, dass die Person es sehen darf. */
    boolean darfLoeschen(UUID ich, UUID dokument) {
        return jdbc.sql("select darf_loeschen(?, ?)")
                .params(dokument, ich)
                .query(Boolean.class)
                .single();
    }

    private List<String> ordner(UUID dokument) {
        return jdbc.sql("select unnest(ordnerpfad(ordner_id)) from dokument where id = ?")
                .param(dokument)
                .query(String.class)
                .list();
    }

    /** Die neueste zuerst. Leer, wenn die Person das Dokument nicht sehen darf. */
    List<Dateiweg> bewegungen(UUID ich, UUID dokument) {
        return jdbc.sql("""
                        select b.id, b.von_pfad as von, b.nach_pfad as nach, b.zustand,
                               coalesce(b.ausgefuehrt_am, b.geplant_am) as am, p.name as person,
                               b.von_quelle_id is not null as von_bestand, b.nach_quelle_id is not null as nach_bestand,
                               b.zustand = 'ausgefuehrt' and f.pfad = b.nach_pfad
                                 and f.quelle_id is not distinct from b.nach_quelle_id
                                 and (:beschreibbar or num_nonnulls(b.von_quelle_id, b.nach_quelle_id) = 0)
                                 and not (d.beschraenkt and case
                                   when b.von_quelle_id is null then starts_with(b.von_pfad, :offen)
                                   else not starts_with(b.nach_pfad, :beschraenkt) end)
                                 and not (not d.beschraenkt and b.von_quelle_id is null
                                          and starts_with(b.von_pfad, :beschraenkt))
                                 and not exists (select from dateibewegung o
                                                  where o.datei_id = f.id and o.zustand = 'geplant') as ruecknehmbar
                          from dateibewegung b join datei f on f.id = b.datei_id join dokument d on d.id = f.dokument_id
                          left join person p on p.id = b.person_id
                         where d.id = :dokument and f.fassung_am is null and
                        """ + SICHTBAR + " order by am desc, b.id desc")
                .param("offen", Ordnerschema.OFFEN + "/")
                .param("beschraenkt", Ordnerschema.BESCHRAENKT + "/")
                .param("beschreibbar", bestand.beschreibbar())
                .param("dokument", dokument)
                .param("ich", ich)
                .query((satz, zeile) -> new Dateiweg(
                        satz.getObject("id", UUID.class),
                        satz.getString("von"),
                        satz.getString("nach"),
                        Dateibewegungen.Zustand.valueOf(
                                satz.getString("zustand").toUpperCase(Locale.ROOT)),
                        satz.getObject("am", OffsetDateTime.class).toInstant(),
                        satz.getString("person"),
                        satz.getBoolean("ruecknehmbar"),
                        satz.getBoolean("von_bestand"),
                        satz.getBoolean("nach_bestand")))
                .list();
    }

    /**
     * Legt die Datei zurück, wie {@link Archivierung#nimmZurueck}. Wirft {@link NichtGefunden}, wenn die Bewegung
     * nicht zu diesem Dokument gehört.
     */
    public void legeZurueck(UUID ich, long nummer, UUID bewegung) {
        if (bewegungen(ich, finde(ich, nummer).id()).stream()
                .noneMatch(weg -> weg.id().equals(bewegung))) {
            throw new NichtGefunden();
        }
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            archivierung.nimmZurueck(ich, bewegung);
            return null;
        }));
    }

    /**
     * Titel und Kategorie, von Hand angegeben. Danach steht auch ein unlesbares Dokument in der Liste. Liegt
     * es schon in einem Ordner, bleibt dessen Kategorie, die ändert {@link Verschieben}.
     *
     * @param kategorie eine vorhandene in beliebiger Schreibweise oder eine neue, leer für keine
     * @param neueKategorie die Person hat bestätigt, dass sie eine neue anlegen will. Sonst wird eine, die sie
     *     nicht kennt, abgelehnt
     */
    public void ergaenze(
            UUID ich, long nummer, @Nullable String titel, @Nullable String kategorie, boolean neueKategorie) {
        Dokument bisher = finde(ich, nummer);
        UUID dokument = bisher.id();
        String neuerTitel = pruefeTitel(titel);
        String kategorieName = bisher.ordnerId() == null ? bereinige(kategorie) : "";
        if (kategorieName.length() > KATEGORIE_HOECHSTENS) {
            throw new Abgelehnt(
                    HttpStatus.BAD_REQUEST,
                    Text.von("dokument.fehler.kategorieZuLang", "hoechstens", KATEGORIE_HOECHSTENS));
        }
        if (!kategorieName.isEmpty() && !neueKategorie && !kategorien.gibtEs(kategorieName)) {
            throw new Abgelehnt(HttpStatus.CONFLICT, rueckfrage(kategorien.aehnliche(kategorieName)));
        }
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            UUID kategorieId = kategorieName.isEmpty() ? null : kategorien.findeOderLegeAn(kategorieName);
            Ergaenzungsstand vorher = angaben(dokument);
            setzeAngaben(
                    ich,
                    dokument,
                    new Ergaenzungsstand(
                            neuerTitel,
                            liegtInOrdner(dokument) ? vorher.kategorie() : kategorieId,
                            Instant.now(),
                            true),
                    null);
            return null;
        }));
    }

    private Ergaenzungsstand angaben(UUID dokument) {
        return jdbc.sql("""
                        select titel, kategorie_id, ergaenzt_am, titel_von_hand from dokument where id = ?
                           for no key update
                        """)
                .param(dokument)
                .query((satz, nr) -> new Ergaenzungsstand(
                        satz.getString("titel"),
                        satz.getObject("kategorie_id", UUID.class),
                        zeitpunkt(satz, "ergaenzt_am"),
                        satz.getBoolean("titel_von_hand")))
                .single();
    }

    private boolean liegtInOrdner(UUID dokument) {
        return jdbc.sql("select ordner_id is not null from dokument where id = ?")
                .param(dokument)
                .query(Boolean.class)
                .single();
    }

    /** Ob Titel und Kategorie noch so sind. In einem Ordner gehört die Kategorie zu dessen Ort. */
    boolean istNoch(UUID dokument, Ergaenzungsstand erwartet) {
        return jdbc.sql("""
                        select titel = ? and (ordner_id is not null or kategorie_id is not distinct from cast(? as uuid))
                          from dokument where id = ?
                        """)
                .params(erwartet.titel(), erwartet.kategorie(), dokument)
                .query(Boolean.class)
                .single();
    }

    /**
     * Setzt, was {@link #ergaenze} ändert. Läuft in einer Transaktion mit {@code Zugriff.alsDienst}. Ob die Person
     * das darf, prüft der Aufrufer.
     *
     * @param nimmtZurueck Eintrag im Protokoll, {@code null}, wenn jemand die Angaben gerade macht
     */
    void setzeAngaben(UUID ich, UUID dokument, Ergaenzungsstand neu, @Nullable UUID nimmtZurueck) {
        Ergaenzungsstand vorher = angaben(dokument);
        jdbc.sql("""
                        update dokument set titel = :titel, titel_von_hand = :vonHand, ergaenzt_am = :ergaenztAm,
                               kategorie_id = case when ordner_id is null then cast(:kategorie as uuid) else kategorie_id end
                         where id = :dokument
                        """)
                .param("titel", neu.titel())
                .param("vonHand", neu.titelVonHand())
                .param(
                        "ergaenztAm",
                        neu.ergaenztAm() == null ? null : neu.ergaenztAm().atOffset(ZoneOffset.UTC),
                        Types.TIMESTAMP_WITH_TIMEZONE)
                .param("kategorie", neu.kategorie())
                .param("dokument", dokument)
                .update();
        protokoll.schreibe(new Aenderung(ich, Verlaufsarten.ERGAENZT, dokument, null, vorher, neu, nimmtZurueck));
    }

    /**
     * Ändert nur den Titel. Läuft in einer Transaktion mit {@code Zugriff.alsDienst} und prüft die Rechte selbst.
     *
     * @param bisher lautet er inzwischen anders, bleibt er stehen
     * @param nimmtZurueck Eintrag im Protokoll, {@code null}, wenn es nicht darum geht, etwas zurückzunehmen
     */
    void benenneUm(UUID ich, UUID dokument, String bisher, String titel, @Nullable UUID nimmtZurueck) {
        String jetzt = jdbc.sql("select d.titel from dokument d where d.id = :dokument and " + SICHTBAR
                        + " for no key update of d")
                .param("dokument", dokument)
                .param("ich", ich)
                .query(String.class)
                .optional()
                .orElseThrow(NichtGefunden::new);
        if (!jetzt.equals(bisher)) {
            throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("dokument.fehler.titelInzwischenGeaendert"));
        }
        jdbc.sql("update dokument set titel = ?, titel_von_hand = true where id = ?")
                .params(titel, dokument)
                .update();
        protokoll.schreibe(new Aenderung(
                ich,
                Verlaufsarten.UMBENANNT,
                dokument,
                null,
                new Titelstand(bisher),
                new Titelstand(titel),
                nimmtZurueck));
    }

    /**
     * Sucht nach dem Titel. Heißt eines genau so, zählen nur solche, sonst alle, deren Titel jedes Wort
     * enthält. Groß- und Kleinschreibung ist egal.
     *
     * @param besitzer wie bei {@link #liste}
     */
    public List<Dokument> mitTitel(UUID ich, @Nullable UUID besitzer, String titel, int hoechstens) {
        String auswahl = """
                 from (
                   select d.*, lower(d.titel) = lower(:titel) as genau,
                          bool_or(lower(d.titel) = lower(:titel)) over () as eines_genau
                     from dokument d
                    where not exists (select from regexp_split_to_table(lower(:titel), '\\s+') wort
                                       where position(wort in lower(d.titel)) = 0)
                      and %s and %s) d
                where d.genau or not d.eines_genau
                order by d.nummer desc limit :hoechstens
                """.formatted(SICHTBAR, GEHOERT);
        return mitOriginalen(jdbc.sql(SPALTEN + auswahl)
                .param("ich", ich)
                .param("besitzer", besitzer)
                .param("titel", titel.strip())
                .param("hoechstens", hoechstens)
                .query(Dokumente::lies)
                .list());
    }

    /**
     * Notizen, in denen alle diese Wörter stehen, die neuesten zuerst.
     *
     * @param besitzer wie bei {@link #liste}
     */
    public List<Dokument> notizenMit(UUID ich, @Nullable UUID besitzer, String woerter, int hoechstens) {
        String auswahl = """
                 from dokument d join notiz n on n.dokument_id = d.id
                where not exists (select from regexp_split_to_table(lower(:woerter), '\\s+') wort
                                   where position(wort in lower(n.text)) = 0)
                  and %s and %s
                order by d.nummer desc limit :hoechstens
                """.formatted(SICHTBAR, GEHOERT);
        return mitOriginalen(jdbc.sql(SPALTEN + auswahl)
                .param("ich", ich)
                .param("besitzer", besitzer)
                .param("woerter", woerter.strip())
                .param("hoechstens", hoechstens)
                .query(Dokumente::lies)
                .list());
    }

    /** Auch wenn es sie gibt und die Person das nur nicht wissen darf. */
    private static Text rueckfrage(List<String> aehnliche) {
        return aehnliche.stream()
                .map(name -> Text.von("dokument.fehler.kategorieName", "name", name))
                .reduce((eine, andere) -> Text.von("dokument.fehler.kategorieOder", "eine", eine, "andere", andere))
                .map(vorschlag -> Text.von("dokument.fehler.kategorieNeuMitVorschlag", "vorschlag", vorschlag))
                .orElse(Text.von("dokument.fehler.kategorieNeu"));
    }

    static String pruefeTitel(@Nullable String eingabe) {
        String titel = bereinige(eingabe);
        if (titel.isEmpty() || titel.length() > TITEL_HOECHSTENS) {
            throw new Abgelehnt(
                    HttpStatus.BAD_REQUEST, Text.von("dokument.fehler.titelLaenge", "hoechstens", TITEL_HOECHSTENS));
        }
        return titel;
    }

    /** Eine Zeile ohne Steuerzeichen und ohne Leerraum an den Enden. */
    private static String bereinige(@Nullable String eingabe) {
        return eingabe == null ? "" : eingabe.replaceAll("\\p{Cntrl}", " ").strip();
    }

    private static @Nullable Instant zeitpunkt(ResultSet satz, String spalte) throws SQLException {
        OffsetDateTime wert = satz.getObject(spalte, OffsetDateTime.class);
        return wert == null ? null : wert.toInstant();
    }

    /** Die sichtbaren unter diesen Dokumenten, in beliebiger Reihenfolge. */
    public List<Dokument> finde(UUID ich, Collection<UUID> ids) {
        return mitOriginalen(jdbc.sql(SPALTEN + " from dokument d where d.id = any (:ids) and " + SICHTBAR)
                .param("ich", ich)
                .param("ids", ids.toArray(UUID[]::new))
                .query(Dokumente::lies)
                .list());
    }

    /** Wie {@link #finde(UUID, Collection)}, wenn die Ids genügen. Das geht auch bei Tausenden schnell. */
    public Set<UUID> sichtbare(UUID ich, Collection<UUID> ids) {
        return jdbc.sql("select d.id from dokument d where d.id = any (:ids) and " + SICHTBAR)
                .param("ich", ich)
                .param("ids", ids.toArray(UUID[]::new))
                .query(UUID.class)
                .set();
    }

    /** Nur die davon, die zum Vorfilter gehören. */
    public Set<UUID> sichtbare(UUID ich, Collection<UUID> ids, Vorfilter vorfilter) {
        return vorfilter
                .setze(jdbc.sql("select d.id from dokument d where d.id = any (:ids) and " + Vorfilter.BEDINGUNG), ich)
                .param("ids", ids.toArray(UUID[]::new))
                .query(UUID.class)
                .set();
    }

    /** Nur die davon, die zum Vorfilter gehören. */
    public List<Dokument> finde(UUID ich, Collection<UUID> ids, Vorfilter vorfilter) {
        return mitOriginalen(vorfilter
                .setze(jdbc.sql(SPALTEN + " from dokument d where d.id = any (:ids) and " + Vorfilter.BEDINGUNG), ich)
                .param("ids", ids.toArray(UUID[]::new))
                .query(Dokumente::lies)
                .list());
    }

    private List<Dokument> mitOriginalen(List<Dokument> dokumente) {
        if (dokumente.isEmpty()) {
            return dokumente;
        }
        Map<UUID, Papieroriginal> originale =
                papieroriginale.zu(dokumente.stream().map(Dokument::id).toList());
        return dokumente.stream()
                .map(dokument -> dokument.mit(originale.getOrDefault(dokument.id(), dokument.original())))
                .toList();
    }

    private static Dokument lies(ResultSet satz, int zeile) throws SQLException {
        return new Dokument(
                satz.getObject("id", UUID.class),
                satz.getLong("nummer"),
                satz.getString("titel"),
                satz.getObject("ordner_id", UUID.class),
                satz.getBoolean("gemeinsam"),
                satz.getObject("datum", LocalDate.class),
                satz.getObject("erstellt_am", OffsetDateTime.class).toInstant(),
                satz.getString("pfad"),
                satz.getString("absender"),
                List.of((String[]) satz.getArray("besitzer").getArray()),
                Papieroriginal.UNGEKLAERT,
                satz.getString("notiz"));
    }
}
