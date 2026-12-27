package io.github.damaurer.wuehlmaus.fakten;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.toList;
import static java.util.stream.Collectors.toMap;

import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Liest Fakten im Namen einer Person, nur aus Dokumenten, die sie sehen darf. */
@Component
public class Faktenauskunft {

    /** Wie sicher ein Wert so im Dokument steht. */
    public enum Pruefstand {
        /** Von einem Bild abgelesen, oder die Prüfziffer ist falsch */
        OFFEN,
        /** Stand als Text in der Datei */
        TEXT,
        PRUEFZIFFER,
        /** Jemand hat im Dokument nachgesehen */
        MENSCH
    }

    /**
     * @param dokument seine Nummer
     * @param bezeichnung fehlt, wenn die Art schon alles sagt
     * @param wert wie im Dokument, nach einer Berichtigung der richtige
     * @param vomBild die Texterkennung hat ihn abgelesen
     * @param fremd gehört dem Absender oder sonst jemandem. Fehlt, wenn es nicht feststeht
     * @param personen Namen, wen es betrifft
     * @param zugeordnet jemand hat selbst gesagt, wem sie gehört
     * @param giltAb fehlt, wenn auch das Datum des Dokuments nicht feststeht
     * @param anfang Stelle im Text der Seite, bis {@code ende}
     */
    public record Faktangabe(
            UUID id,
            long dokument,
            Faktart art,
            @Nullable String bezeichnung,
            String wert,
            Pruefstand pruefung,
            boolean vomBild,
            @Nullable Boolean fremd,
            List<String> personen,
            boolean gemeinsam,
            boolean zugeordnet,
            @Nullable LocalDate giltAb,
            @Nullable LocalDate gueltigBis,
            int seite,
            int anfang,
            int ende) {

        /** Wie das Dokument oder sonst die Art sie nennt. */
        public Text was() {
            return bezeichnung == null ? art.text() : Text.von("allgemein.wortlaut", "text", bezeichnung);
        }
    }

    /**
     * Woran sich ein Fakt auch dann wiederfinden lässt, wenn das Dokument neu gelesen ist.
     *
     * @param gelesen Vergleichswert, wie er im Text steht
     */
    public record Kennung(UUID dokument, Faktart art, String gelesen) {}

    /**
     * @param vergleichswert unabhängig von der Schreibweise, nach einer Berichtigung der des richtigen Werts
     * @param personen Ids, wen es betrifft
     */
    public record Fund(
            Kennung kennung, String vergleichswert, Dokument dokument, Faktangabe angabe, List<UUID> personen) {

        /**
         * Ob die Angabe zu einer Frage nach diesen Personen gehört.
         *
         * @param gefragt leer für alle
         */
        public boolean betrifft(Set<UUID> gefragt) {
            return angabe.gemeinsam()
                    || (gefragt.isEmpty()
                            ? !personen.isEmpty()
                            : personen.stream().anyMatch(gefragt::contains));
        }
    }

    /**
     * @param bezeichnung nur für {@link Faktart#NUMMER}, zum Beispiel {@code kundennummer}
     * @param personen wen es betreffen soll, leer für alle
     * @param auchGemeinsame auch was für alle zusammen gilt
     */
    public record Gesucht(Faktart art, @Nullable String bezeichnung, Set<UUID> personen, boolean auchGemeinsame) {}

    /**
     * @param aktuelle je Person der neueste gültige Wert, bei Kundennummern und Ähnlichem je Absender
     * @param weitere alle anderen, neueste zuerst
     */
    public record Auskunft(List<Fund> aktuelle, List<Fund> weitere) {}

    /**
     * Seit wann und bis wann ein Wert in den Dokumenten gilt.
     *
     * @param fund wo er am sichersten steht, sonst das neueste Dokument
     * @param zuerst der früheste Tag, ab dem er gilt. Fehlt, wenn kein Dokument einen nennt
     * @param zuletzt der späteste, höchstens heute
     * @param gueltigBis der späteste Tag, den ein Dokument nennt
     * @param kuenftig gilt erst ab einem späteren Tag
     * @param falsch Die Prüfziffer stimmt nirgends
     */
    public record Wertverlauf(
            Fund fund,
            @Nullable LocalDate zuerst,
            @Nullable LocalDate zuletzt,
            @Nullable LocalDate gueltigBis,
            boolean kuenftig,
            boolean falsch) {}

    private record Zeile(Kennung kennung, String vergleichswert, List<UUID> personen, Faktangabe angabe) {}

    /** Derselbe Wert steht oft in vielen Dokumenten. */
    private record Wert(
            String vergleichswert,
            Fund fund,
            boolean brauchbar,
            boolean gueltig,
            @Nullable LocalDate giltAb) {}

    private static final int WEITERE_HOECHSTENS = 10;

    private static final String ABFRAGE = """
            select g.*, d.nummer as dokument_nummer, s.gewinnung in ('texterkennung', 'textebene_scan') as vom_bild,
                   array(select p.name from person p where p.id = any (g.personen) order by lower(p.name)) as namen
              from fakt_geltung g join dokument d on d.id = g.dokument_id
              join seite s on s.dokument_id = g.dokument_id and s.nr = g.seite
            """;

    /** „Kunden-Nr.“ und „Kundennummer“ sind dasselbe. */
    private static final String MIT_BEZEICHNUNG = """
             and (cast(:bezeichnung as text) is null
               or regexp_replace(regexp_replace(lower(g.bezeichnung), '[^[:alpha:]]', '', 'g'), 'nr$', 'nummer')
                  = :bezeichnung)
            """;

    private static final Comparator<@Nullable LocalDate> NEUESTE_ZUERST =
            Comparator.nullsLast(Comparator.<LocalDate>reverseOrder());

    private static final Comparator<Wert> BESTER_ZUERST = Comparator.comparing(Wert::brauchbar)
            .thenComparing(Wert::gueltig)
            .reversed()
            .thenComparing(Wert::giltAb, NEUESTE_ZUERST)
            .thenComparing(wert -> wert.fund().angabe().pruefung() == Pruefstand.OFFEN)
            .thenComparing(wert -> -wert.fund().angabe().dokument());

    private final JdbcClient jdbc;
    private final Dokumente dokumente;
    private final ZoneId zeitzone;

    Faktenauskunft(JdbcClient jdbc, Dokumente dokumente, @Value("${wuehlmaus.zeitzone}") ZoneId zeitzone) {
        this.jdbc = jdbc;
        this.dokumente = dokumente;
        this.zeitzone = zeitzone;
    }

    /**
     * Alle Fakten eines Dokuments, wie sie darin aufeinanderfolgen, ohne {@link #vertragsangaben}. Die eigene Anschrift steht in
     * jedem Brief und fehlt deshalb auch.
     */
    public List<Faktangabe> zuDokument(UUID ich, long nummer) {
        return jdbc
                .sql(
                        ABFRAGE
                                + " where g.dokument_id = ? and g.art not in ('vertrag', 'anschrift') order by g.seite, g.anfang, g.id")
                .param(dokumente.finde(ich, nummer).id())
                .query(Faktenauskunft::lies)
                .list()
                .stream()
                .map(Zeile::angabe)
                .toList();
    }

    /** Fristen, die an einem dieser Tage enden, die früheste zuerst. Fristen ohne genauen Tag sind nicht dabei. */
    List<Fund> fristen(UUID ich, Vorfilter vorfilter, LocalDate von, LocalDate bis) {
        List<Zeile> zeilen = jdbc.sql(ABFRAGE + """
                         where g.art = 'frist' and length(g.vergleichswert) = 10
                           and g.vergleichswert collate "C" between :von and :bis
                         order by g.vergleichswert collate "C", d.nummer, g.seite, g.anfang, g.id
                        """)
                .param("von", von.toString())
                .param("bis", bis.toString())
                .query(Faktenauskunft::lies)
                .list();
        List<UUID> ids = zeilen.stream()
                .map(zeile -> zeile.kennung().dokument())
                .distinct()
                .toList();
        return zuDokumenten(zeilen, dokumente.finde(ich, ids, vorfilter)).stream()
                .map(Sichtbar::fund)
                .toList();
    }

    /** Jedes genaue Datum in dieser Zeit, das keine Frist ist. Was davon ein Termin ist, sagen die {@link Terminregeln}. */
    List<Fund> daten(UUID ich, Vorfilter vorfilter, LocalDate von, LocalDate bis) {
        List<Zeile> zeilen = jdbc.sql(ABFRAGE + """
                         where g.art = 'datum' and length(g.vergleichswert) = 10
                           and g.vergleichswert collate "C" between :von and :bis
                         order by g.vergleichswert collate "C", d.nummer, g.seite, g.anfang, g.id
                        """)
                .param("von", von.toString())
                .param("bis", bis.toString())
                .query(Faktenauskunft::lies)
                .list();
        List<UUID> ids = zeilen.stream()
                .map(zeile -> zeile.kennung().dokument())
                .distinct()
                .toList();
        return zuDokumenten(zeilen, dokumente.finde(ich, ids, vorfilter)).stream()
                .map(Sichtbar::fund)
                .toList();
    }

    /** Jedes genaue Datum in diesem Dokument, das keine Frist ist. */
    List<Fund> daten(UUID ich, UUID dokument) {
        List<Zeile> zeilen = jdbc.sql(ABFRAGE + """
                         where g.dokument_id = :dokument and g.art = 'datum' and length(g.vergleichswert) = 10
                         order by g.seite, g.anfang, g.id
                        """)
                .param("dokument", dokument)
                .query(Faktenauskunft::lies)
                .list();
        return sichtbare(ich, zeilen).stream().map(Sichtbar::fund).toList();
    }

    /** Der Text gleich hinter diesen Angaben, je Id. */
    Map<UUID, String> danach(Collection<Fund> funde, int zeichen) {
        Map<UUID, String> ergebnis = new HashMap<>();
        if (!funde.isEmpty()) {
            jdbc.sql("""
                            select f.id, substr(s.text, f.ende + 1, :zeichen) as danach
                              from fakt f join seite s on s.dokument_id = f.dokument_id and s.nr = f.seite
                             where f.id = any (:ids)
                            """)
                    .param("zeichen", zeichen)
                    .param("ids", funde.stream().map(fund -> fund.angabe().id()).toArray(UUID[]::new))
                    .query(satz -> {
                        ergebnis.put(satz.getObject("id", UUID.class), satz.getString("danach"));
                    });
        }
        return ergebnis;
    }

    /** Bescheiddaten aus Dokumenten, in denen mindestens eines in dieser Zeit liegt. */
    List<Fund> bescheiddaten(UUID ich, Vorfilter vorfilter, LocalDate von, LocalDate bis) {
        List<UUID> ids = jdbc.sql("""
                        select distinct dokument_id from fakt_geltung
                         where art = 'bescheiddatum' and vergleichswert collate "C" between ? and ?
                        """)
                .params(von.toString(), bis.toString())
                .query(UUID.class)
                .list();
        return bescheiddaten(
                ich,
                dokumente.finde(ich, ids, vorfilter).stream().map(Dokument::id).toList());
    }

    List<Fund> bescheiddaten(UUID ich, Collection<UUID> ids) {
        List<Zeile> zeilen = jdbc.sql(ABFRAGE + """
                         where g.dokument_id = any (:dokumente) and g.art = 'bescheiddatum'
                         order by g.vergleichswert collate "C", d.nummer, g.id
                        """)
                .param("dokumente", ids.toArray(UUID[]::new))
                .query(Faktenauskunft::lies)
                .list();
        return sichtbare(ich, zeilen).stream().map(Sichtbar::fund).toList();
    }

    /** Was diese Dokumente über Verträge sagen. Den Wert liest {@link Vertragsangabe#aus}. */
    public List<Fund> vertragsangaben(UUID ich, Collection<UUID> ids) {
        List<Zeile> zeilen = jdbc.sql(ABFRAGE + """
                         where g.dokument_id = any (:dokumente) and g.art = 'vertrag'
                         order by g.dokument_id, g.seite, g.anfang, g.id
                        """)
                .param("dokumente", ids.toArray(UUID[]::new))
                .query(Faktenauskunft::lies)
                .list();
        return sichtbare(ich, zeilen).stream().map(Sichtbar::fund).toList();
    }

    /** Alles, was zum Bezahlen eines Dokuments wichtig sein kann, wie es darin aufeinanderfolgt. */
    public List<Fund> zahlungsangaben(UUID ich, UUID dokument) {
        List<Zeile> zeilen = jdbc.sql(ABFRAGE + """
                         where g.dokument_id = :dokument and g.art in ('iban', 'nummer', 'betrag', 'frist')
                         order by g.seite, g.anfang, g.id
                        """)
                .param("dokument", dokument)
                .query(Faktenauskunft::lies)
                .list();
        return sichtbare(ich, zeilen).stream().map(Sichtbar::fund).toList();
    }

    /** Was in einem Text steht, zum Beispiel die Steuernummer. */
    public record Textfund(Text was, String wert) {}

    /**
     * Welche Nummern in einem selbst geschriebenen Text stehen: alle, die in einem sichtbaren Dokument vorkommen, egal wie
     * sie geschrieben sind, und jede IBAN, Steuernummer und Steuer-ID.
     */
    public List<Textfund> imText(UUID ich, String text) {
        List<Zeile> zeilen = jdbc.sql(ABFRAGE + """
                         where g.art in ('iban', 'steuer_id', 'steuernummer', 'nummer') and length(g.vergleichswert) >= 6
                           and strpos(:text, g.vergleichswert) > 0
                         order by g.art, d.nummer desc, g.id
                        """)
                .param("text", Werte.zeichen(text))
                .query(Faktenauskunft::lies)
                .list();
        Map<String, Textfund> funde = new LinkedHashMap<>();
        for (Fakt nummer : Muster.in(1, text)) {
            funde.putIfAbsent(nummer.vergleichswert(), new Textfund(nummer.art().text(), nummer.wert()));
        }
        for (Sichtbar sichtbar : sichtbare(ich, zeilen)) {
            Faktangabe angabe = sichtbar.fund().angabe();
            funde.putIfAbsent(Werte.zeichen(angabe.wert()), new Textfund(angabe.was(), angabe.wert()));
        }
        return List.copyOf(funde.values());
    }

    /** Alle Beträge und Fristen dieser Dokumente, wie sie darin aufeinanderfolgen. */
    public List<Fund> betraegeUndFristen(UUID ich, Collection<UUID> ids) {
        List<Zeile> zeilen = jdbc.sql(ABFRAGE + """
                         where g.dokument_id = any (:dokumente) and g.art in ('betrag', 'frist')
                         order by g.dokument_id, g.seite, g.anfang, g.id
                        """)
                .param("dokumente", ids.toArray(UUID[]::new))
                .query(Faktenauskunft::lies)
                .list();
        return sichtbare(ich, zeilen).stream().map(Sichtbar::fund).toList();
    }

    /** Fehlt etwas davon inzwischen, fehlt es auch im Ergebnis. */
    public Map<Kennung, Fund> finde(UUID ich, Collection<Kennung> kennungen) {
        if (kennungen.isEmpty()) {
            return Map.of();
        }
        List<Kennung> liste = List.copyOf(new LinkedHashSet<>(kennungen));
        List<Zeile> zeilen = jdbc.sql(ABFRAGE + """
                         where (g.dokument_id, g.art, g.gelesen_vergleichswert) in (
                           select * from unnest(cast(:dokumente as uuid[]), cast(:arten as text[]), cast(:werte as text[])))
                         order by g.id
                        """)
                .param("dokumente", liste.stream().map(Kennung::dokument).toArray(UUID[]::new))
                .param("arten", liste.stream().map(k -> k.art().gespeichert()).toArray(String[]::new))
                .param("werte", liste.stream().map(Kennung::gelesen).toArray(String[]::new))
                .query(Faktenauskunft::lies)
                .list();
        return sichtbare(ich, zeilen).stream()
                .collect(toMap(fund -> fund.zeile().kennung(), Sichtbar::fund, (erste, w) -> erste));
    }

    /** Nummern in diesen Dokumenten, von denen jemand selbst gesagt hat, wem sie gehören. */
    public List<Fund> zugeordnete(UUID ich, Collection<UUID> dokumente) {
        if (dokumente.isEmpty()) {
            return List.of();
        }
        List<Zeile> zeilen = jdbc.sql(
                        ABFRAGE + " where g.dokument_id = any (:dokumente) and g.zugeordnet order by g.id")
                .param("dokumente", dokumente.toArray(UUID[]::new))
                .query(Faktenauskunft::lies)
                .list();
        return sichtbare(ich, zeilen).stream().map(Sichtbar::fund).toList();
    }

    /**
     * Nummern, die zu dieser Frage passen würden, hätte nicht jemand gesagt, dass sie anderen gehören. Neueste
     * zuerst. Ein LLM könnte sie im Dokument trotzdem für die gesuchten halten.
     */
    public List<Fund> umgehaengte(UUID ich, Gesucht gesucht) {
        List<Zeile> zeilen = jdbc.sql(
                        ABFRAGE + """
                         where g.art = :art and g.zugeordnet and not g.gemeinsam
                           and case when cardinality(cast(:personen as uuid[])) = 0 then cardinality(g.personen) = 0
                             else not g.personen && cast(:personen as uuid[])
                               and (d.gemeinsam or g.person_id = any (cast(:personen as uuid[])) or exists (
                                 select from dokument_besitzer b
                                  where b.dokument_id = d.id and b.person_id = any (cast(:personen as uuid[]))))
                           end
                        """ + MIT_BEZEICHNUNG + " order by g.gilt_ab desc nulls last, d.nummer desc, g.id")
                .param("art", gesucht.art().gespeichert())
                .param("bezeichnung", gesucht.bezeichnung())
                .param("personen", gesucht.personen().toArray(UUID[]::new))
                .query(Faktenauskunft::lies)
                .list();
        return sichtbare(ich, zeilen).stream().map(Sichtbar::fund).toList();
    }

    /** Dieselbe Nummer in anderen Dokumenten, soweit sie dort bei denselben Personen steht. */
    List<Fund> gleiche(UUID ich, Fund fund) {
        List<Zeile> zeilen = jdbc.sql(ABFRAGE + """
                         where g.art = :art and g.vergleichswert = :wert and g.dokument_id <> :dokument
                           and g.fremd is not distinct from cast(:fremd as boolean)
                           and g.gemeinsam = :gemeinsam and g.personen = cast(:personen as uuid[])
                         order by d.nummer desc, g.id
                        """)
                .param("art", fund.kennung().art().gespeichert())
                .param("wert", Werte.zeichen(fund.angabe().wert()))
                .param("dokument", fund.kennung().dokument())
                .param("fremd", fund.angabe().fremd())
                .param("gemeinsam", fund.angabe().gemeinsam())
                .param("personen", fund.personen().toArray(UUID[]::new))
                .query(Faktenauskunft::lies)
                .list();
        return sichtbare(ich, zeilen).stream().map(Sichtbar::fund).toList();
    }

    /**
     * Welcher Wert heute gilt. Entscheidend ist das Datum, ab dem er gilt, nie der Tag des Einlesens. Was mit
     * falscher Prüfziffer dasteht, kommt nur infrage, wenn es nichts anderes gibt.
     */
    public Auskunft schlageNach(UUID ich, Gesucht gesucht) {
        return schlageNach(ich, gesucht, LocalDate.now(zeitzone));
    }

    Auskunft schlageNach(UUID ich, Gesucht gesucht, LocalDate heute) {
        // Eine Kontonummer steht oft in Tausenden Dokumenten. Es reicht je Wert das neueste, getrennt nach allem,
        // was darüber entscheidet, welcher Wert gilt.
        List<Zeile> zeilen = jdbc.sql(ABFRAGE + """
                         where g.id = any (array(
                           select distinct on (vergleichswert, personen, gemeinsam, absender_id, offen, kuenftig) id
                             from (
                               select g.*, d.absender_id, d.nummer, g.pruefung = 'offen' as offen,
                                      g.gilt_ab > :heute as kuenftig
                                 from fakt_geltung g join dokument d on d.id = g.dokument_id
                                where g.art = :art and g.fremd is false
                        """ + MIT_BEZEICHNUNG + """
                             ) infrage
                            where :auchGemeinsame and gemeinsam or case when cardinality(cast(:personen as uuid[])) = 0
                              then cardinality(personen) > 0 else personen && cast(:personen as uuid[]) end
                            order by vergleichswert, personen, gemeinsam, absender_id, offen, kuenftig,
                                     gilt_ab desc nulls last, nummer desc))
                        """)
                .param("heute", heute)
                .param("art", gesucht.art().gespeichert())
                .param("bezeichnung", gesucht.bezeichnung())
                .param("auchGemeinsame", gesucht.auchGemeinsame())
                .param("personen", gesucht.personen().toArray(UUID[]::new))
                .query(Faktenauskunft::lies)
                .list();
        List<Sichtbar> sichtbar = sichtbare(ich, zeilen);
        Map<String, Wert> aktuelle = new LinkedHashMap<>();
        gruppen(gesucht, sichtbar).stream()
                .flatMap(gruppe -> werte(gruppe, heute).values().stream().min(BESTER_ZUERST).stream())
                .sorted(BESTER_ZUERST)
                .forEach(wert -> aktuelle.putIfAbsent(wert.vergleichswert(), wert));
        List<Fund> weitere = werte(sichtbar, heute).entrySet().stream()
                .filter(eintrag -> !aktuelle.containsKey(eintrag.getKey()))
                .map(Map.Entry::getValue)
                .sorted(BESTER_ZUERST)
                .limit(WEITERE_HOECHSTENS)
                .map(Wert::fund)
                .toList();
        return new Auskunft(aktuelle.values().stream().map(Wert::fund).toList(), weitere);
    }

    /**
     * Alle Werte, die eine Person betreffen, der neueste zuerst. Welcher davon gilt, entscheidet diese Klasse hier nicht.
     *
     * <p>Kündigt ein Dokument einen Wert für später an, gilt er auch dann noch nicht, wenn ihn ein neueres schon ohne
     * Tag nennt.
     */
    public List<Wertverlauf> verlauf(UUID ich, Gesucht gesucht, LocalDate heute) {
        record Tage(
                UUID fakt,
                @Nullable LocalDate zuerst,
                @Nullable LocalDate zuletzt,
                @Nullable LocalDate gueltigBis,
                boolean kuenftig,
                boolean falsch) {}
        List<Tage> werte = jdbc.sql("""
                        with infrage as (
                          select g.id, g.vergleichswert, g.gilt_ab, g.gueltig_bis, g.pruefung = 'offen' as offen, d.nummer,
                                 g.gilt_ab > :heute or g.gueltig_ab is null and d.datum >=
                                   min(d.datum) filter (where g.gueltig_ab > :heute) over (partition by g.vergleichswert)
                                   as wartet
                            from fakt_geltung g join dokument d on d.id = g.dokument_id
                           where g.art = :art and g.fremd is false
                             and (:auchGemeinsame and g.gemeinsam or g.personen && cast(:personen as uuid[]))
                        """ + MIT_BEZEICHNUNG + """
                        ), einzeln as (
                          select id, vergleichswert, gilt_ab, gueltig_bis, offen, nummer, coalesce(wartet, false) as wartet
                            from infrage)
                        select (array_agg(id order by offen, wartet, gilt_ab desc nulls last, nummer desc))[1] as fakt,
                               min(gilt_ab) filter (where not wartet) as zuerst,
                               max(gilt_ab) filter (where not wartet) as zuletzt,
                               max(gueltig_bis) as gueltig_bis, bool_and(wartet) as kuenftig,
                               :mitPruefziffer and bool_and(offen) as falsch
                          from einzeln group by vergleichswert
                         order by zuletzt desc nulls last, max(nummer) desc
                        """)
                .param("heute", heute)
                .param("art", gesucht.art().gespeichert())
                .param("bezeichnung", gesucht.bezeichnung())
                .param("auchGemeinsame", gesucht.auchGemeinsame())
                .param("personen", gesucht.personen().toArray(UUID[]::new))
                .param("mitPruefziffer", gesucht.art().mitPruefziffer())
                .query(Tage.class)
                .list();
        List<Zeile> zeilen = jdbc.sql(ABFRAGE + " where g.id = any (:fakten)")
                .param("fakten", werte.stream().map(Tage::fakt).toArray(UUID[]::new))
                .query(Faktenauskunft::lies)
                .list();
        Map<UUID, Fund> funde = sichtbare(ich, zeilen).stream()
                .map(Sichtbar::fund)
                .collect(toMap(fund -> fund.angabe().id(), Function.identity()));
        return werte.stream()
                .filter(wert -> funde.containsKey(wert.fakt()))
                .map(wert -> new Wertverlauf(
                        funde.get(wert.fakt()),
                        wert.zuerst(),
                        wert.zuletzt(),
                        wert.gueltigBis(),
                        wert.kuenftig(),
                        wert.falsch()))
                .toList();
    }

    private record Sichtbar(Zeile zeile, Dokument dokument) {

        Fund fund() {
            return new Fund(zeile.kennung(), zeile.vergleichswert(), dokument, zeile.angabe(), zeile.personen());
        }
    }

    /** Der Zeilenschutz lässt nichts anderes durch. Er soll aber nur das zweite Netz sein. */
    private List<Sichtbar> sichtbare(UUID ich, List<Zeile> zeilen) {
        return zuDokumenten(
                zeilen,
                dokumente.finde(
                        ich,
                        zeilen.stream()
                                .map(zeile -> zeile.kennung().dokument())
                                .distinct()
                                .toList()));
    }

    private static List<Sichtbar> zuDokumenten(List<Zeile> zeilen, List<Dokument> dokumente) {
        Map<UUID, Dokument> sichtbar = dokumente.stream().collect(toMap(Dokument::id, Function.identity()));
        return zeilen.stream()
                .filter(zeile -> sichtbar.containsKey(zeile.kennung().dokument()))
                .map(zeile -> new Sichtbar(zeile, sichtbar.get(zeile.kennung().dokument())))
                .toList();
    }

    /** Was für sich steht: Jede Person hat eine eigene Steuernummer, und jede Firma vergibt eigene Kundennummern. */
    private static Collection<List<Sichtbar>> gruppen(Gesucht gesucht, List<Sichtbar> zeilen) {
        if (gesucht.art() == Faktart.NUMMER) {
            record Gruppe(List<UUID> personen, @Nullable String absender) {}
            return zeilen.stream()
                    .collect(groupingBy(
                            z -> new Gruppe(z.zeile().personen(), z.dokument().absender())))
                    .values();
        }
        Set<UUID> personen = new LinkedHashSet<>(gesucht.personen());
        if (personen.isEmpty()) {
            zeilen.forEach(z -> personen.addAll(z.zeile().personen()));
        }
        if (personen.isEmpty()) {
            return List.of(zeilen);
        }
        List<List<Sichtbar>> gruppen = new ArrayList<>();
        for (UUID person : personen) {
            gruppen.add(zeilen.stream()
                    .filter(z -> z.zeile().personen().contains(person)
                            || z.zeile().angabe().gemeinsam())
                    .toList());
        }
        return gruppen;
    }

    /** Je Wert das beste Dokument: lieber eines, in dem er sicher steht, sonst das neueste. */
    private static Map<String, Wert> werte(List<Sichtbar> zeilen, LocalDate heute) {
        Map<String, Wert> ergebnis = new LinkedHashMap<>();
        zeilen.stream()
                .collect(groupingBy(z -> z.zeile().vergleichswert(), LinkedHashMap::new, toList()))
                .forEach((vergleichswert, gleiche) -> {
                    Comparator<Sichtbar> neuestes =
                            Comparator.comparing(z -> z.zeile().angabe().giltAb(), NEUESTE_ZUERST);
                    // Was erst in Zukunft gilt, macht einen Wert nicht neuer, solange er auch heute schon gilt.
                    Sichtbar letztes = gleiche.stream()
                            .min(Comparator.<Sichtbar, Boolean>comparing(z -> kuenftig(z, heute))
                                    .thenComparing(neuestes))
                            .orElseThrow();
                    Sichtbar bestes = gleiche.stream()
                            .min(Comparator.<Sichtbar, Boolean>comparing(
                                            z -> z.zeile().angabe().pruefung() == Pruefstand.OFFEN)
                                    .thenComparing(z -> kuenftig(z, heute))
                                    .thenComparing(neuestes)
                                    .thenComparing(z -> -z.dokument().nummer()))
                            .orElseThrow();
                    Faktangabe angabe = bestes.zeile().angabe();
                    LocalDate bis = letztes.zeile().angabe().gueltigBis();
                    ergebnis.put(
                            vergleichswert,
                            new Wert(
                                    vergleichswert,
                                    bestes.fund(),
                                    !(angabe.art().mitPruefziffer() && angabe.pruefung() == Pruefstand.OFFEN),
                                    !kuenftig(letztes, heute) && (bis == null || !bis.isBefore(heute)),
                                    letztes.zeile().angabe().giltAb()));
                });
        return ergebnis;
    }

    private static boolean kuenftig(Sichtbar sichtbar, LocalDate heute) {
        LocalDate ab = sichtbar.zeile().angabe().giltAb();
        return ab != null && ab.isAfter(heute);
    }

    /** @return {@code null}, wenn es die Angabe nicht mehr gibt */
    public @Nullable Fund fund(UUID ich, Faktangabe angabe) {
        return fund(ich, angabe.id()).orElse(null);
    }

    /** Wirft {@link NichtGefunden}, auch wenn das Dokument inzwischen neu gelesen ist und der Fakt deshalb fehlt. */
    Fund finde(UUID ich, long nummer, UUID fakt) {
        return fund(ich, fakt)
                .filter(fund -> fund.dokument().nummer() == nummer)
                .orElseThrow(NichtGefunden::new);
    }

    private Optional<Fund> fund(UUID ich, UUID fakt) {
        List<Zeile> zeilen = jdbc.sql(ABFRAGE + " where g.id = ?")
                .param(fakt)
                .query(Faktenauskunft::lies)
                .list();
        return sichtbare(ich, zeilen).stream().map(Sichtbar::fund).findFirst();
    }

    private static Zeile lies(ResultSet satz, int nr) throws SQLException {
        Faktart art = Faktart.aus(satz.getString("art"));
        return new Zeile(
                new Kennung(satz.getObject("dokument_id", UUID.class), art, satz.getString("gelesen_vergleichswert")),
                satz.getString("vergleichswert"),
                List.of((UUID[]) satz.getArray("personen").getArray()),
                new Faktangabe(
                        satz.getObject("id", UUID.class),
                        satz.getLong("dokument_nummer"),
                        art,
                        satz.getString("bezeichnung"),
                        satz.getString("wert"),
                        Pruefstand.valueOf(satz.getString("pruefung").toUpperCase(Locale.ROOT)),
                        satz.getBoolean("vom_bild"),
                        satz.getObject("fremd", Boolean.class),
                        List.of((String[]) satz.getArray("namen").getArray()),
                        satz.getBoolean("gemeinsam"),
                        satz.getBoolean("zugeordnet"),
                        satz.getObject("gilt_ab", LocalDate.class),
                        satz.getObject("gueltig_bis", LocalDate.class),
                        satz.getInt("seite"),
                        satz.getInt("anfang"),
                        satz.getInt("ende")));
    }
}
