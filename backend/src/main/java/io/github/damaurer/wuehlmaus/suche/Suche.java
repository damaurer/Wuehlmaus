package io.github.damaurer.wuehlmaus.suche;

import static java.util.stream.Collectors.toMap;
import static java.util.stream.Collectors.toSet;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.modelle.EingebautesModell;
import io.github.damaurer.wuehlmaus.modelle.EingebautesModell.Vektor;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Sucht Dokumente nach Wortlaut und Bedeutung zugleich.
 *
 * <p>Die Bedeutung findet Umschreibungen, der Wortlaut Nummern und Namen. Beides liefern Funktionen
 * der Datenbank (V13__suche.sql), die nur Dokumente berücksichtigen, die die Person sehen darf.
 */
@Component
public class Suche {

    public static final int ZEICHEN_HOECHSTENS = 500;

    /**
     * So viel zählt es, wenn alle Wörter der Frage in einem Abschnitt stehen, gemessen an der
     * Ähnlichkeit der Bedeutung (1 heißt gleich). Siehe docs/messungen/suche.md.
     */
    private static final double GEWICHT_WORTLAUT = 0.3;

    /** So viele Abschnitte liefern Wortlaut und Bedeutung jeweils höchstens. */
    private static final int ABSCHNITTE = 200;

    /** Der Anfang von Abfragen, die aus {@code abschnitt a} einen {@link Fund} machen. */
    private static final String FUND = """
            select a.id, a.dokument_id as dokument, a.seite, a.text,
                   case when a.vektor_modell = :modell
                        then 1 - (a.vektor <=> cast(:vektor as vector)) end as aehnlichkeit,
                   coalesce((select avg((a.volltext @@ wort)::int) from suchwoerter(:frage) wort), 0) as wortlaut
            """;

    /** Zeichen ohne eigene Bedeutung, in Texten kommen sie praktisch nicht vor. */
    private static final char MARKE_ANFANG = '\uE000';

    private static final char MARKE_ENDE = '\uE001';

    /**
     * Darunter passt die Bedeutung nicht mehr. Grüße, Dank und Plauderei liegen fast immer darunter, Fragen zu
     * vorhandenen Dokumenten fast immer darüber. Siehe docs/messungen/suche.md.
     */
    private static final double PASST_AB = 0.5;

    /** Ohne das eingebaute Modell zählt, ob so viele Wörter der Frage in einem Abschnitt stehen. */
    private static final double PASST_AB_WORTLAUT = 0.5;

    private static final int DOKUMENTE = 20;
    private static final int STELLEN_JE_DOKUMENT = 3;

    /** So viele Dokumente stehen höchstens vorn, nur weil Jahr, Absender oder Kategorie zur Frage passen. */
    private static final int BEVORZUGT = 3;

    /** Sie stehen in vielen Namen und sagen nichts über den Absender. */
    private static final String RECHTSFORMEN = "\\m(gmbh|mbh|ag|kg|kgaa|ohg|gbr|ug|se|eg|e\\.? ?v|co|deutsche[rs]?)\\M";

    /**
     * Leere Angaben schränken nicht ein.
     *
     * @param besitzer nur Dokumente dieser Personen samt den gemeinsamen
     * @param jahre denen das Dokument zugeordnet ist, eines davon genügt
     */
    public record Filter(
            Set<UUID> besitzer, Set<Integer> jahre, Set<UUID> arten, Set<UUID> kategorien, Set<UUID> absender) {

        public static final Filter ALLES = bei(Set.of());

        public static Filter bei(Set<UUID> besitzer) {
            return new Filter(besitzer, Set.of(), Set.of(), Set.of(), Set.of());
        }
    }

    /**
     * Ein Wort, das zur Frage passt, auch in anderer Beugung.
     *
     * @param ende hinter dem letzten Zeichen
     */
    public record Marke(int anfang, int ende) {}

    /**
     * @param text ein Abschnitt, genau so steht er auf der Seite
     * @param marken in {@code text}, leer, wenn nur die Bedeutung passt
     */
    public record Stelle(int seite, String text, List<Marke> marken) {}

    /**
     * Eine Stelle in einem geöffneten Dokument. Alle Angaben zählen Zeichen im Text der ganzen Seite.
     *
     * @param marken leer, wenn nur die Bedeutung passt
     */
    public record Fundstelle(int seite, int anfang, int ende, List<Marke> marken) {}

    /** @param stellen die besten zuerst */
    public record Treffer(Dokument dokument, List<Stelle> stellen) {}

    /**
     * @param nurWortlaut das eingebaute Modell war nicht bereit, Umschreibungen fehlen deshalb
     * @param treffer die besten zuerst
     */
    public record Suchergebnis(boolean nurWortlaut, List<Treffer> treffer) {}

    /** @param aehnlichkeit fehlt, solange es für den Abschnitt keinen Vektor gibt */
    private record Fund(
            UUID id,
            UUID dokument,
            int seite,
            String text,
            @Nullable Double aehnlichkeit,
            double wortlaut) {}

    private record Bewertet(Fund fund, double punkte) {}

    private final JdbcClient jdbc;
    private final EingebautesModell modell;
    private final Dokumente dokumente;

    Suche(JdbcClient jdbc, EingebautesModell modell, Dokumente dokumente) {
        this.jdbc = jdbc;
        this.modell = modell;
        this.dokumente = dokumente;
    }

    public Suchergebnis suche(UUID ich, String frage, Filter filter) {
        String gesucht = pruefe(frage);
        Optional<Vektor> vektor = modell.berechneFrage(gesucht);
        return new Suchergebnis(
                vektor.isEmpty(),
                treffer(ich, gesucht, funde(gesucht, vektor.orElse(null), filter), Set.of(), fund -> true, DOKUMENTE));
    }

    /**
     * Wie {@link #suche}, aber nur, was wirklich zur Frage passt. Zu einem Gruß ist das nichts. Gefundene
     * Dokumente enthalten trotzdem nicht unbedingt die Antwort.
     *
     * <p>Nennt die Frage einen Absender oder eine Kategorie, stehen solche Dokumente vorn, ebenso die zu den
     * Jahren. Andere fallen nicht weg, denn bei vielen Dokumenten fehlen diese Angaben, und die Antwort kann
     * auch in einem aus einem anderen Jahr stehen.
     *
     * @param besitzer nur Dokumente dieser Personen samt den gemeinsamen, leer für alle
     * @param jahre um die es in der Frage geht
     */
    public List<Treffer> passende(UUID ich, String frage, Set<UUID> besitzer, Set<Integer> jahre, int hoechstens) {
        String gesucht = pruefe(frage);
        Vektor vektor = modell.berechneFrage(gesucht).orElse(null);
        Predicate<Fund> passt = vektor == null
                ? fund -> fund.wortlaut() >= PASST_AB_WORTLAUT
                // Nummern und Namen allein haben kaum Bedeutung, dafür stehen sie wörtlich da.
                : fund -> fund.wortlaut() == 1 || fund.aehnlichkeit() != null && fund.aehnlichkeit() >= PASST_AB;
        List<Fund> funde = funde(gesucht, vektor, Filter.bei(besitzer));
        Filter genauer =
                new Filter(besitzer, jahre, Set.of(), genannte("kategorie", gesucht), genannte("absender", gesucht));
        List<Fund> bevorzugt = genauer.equals(Filter.bei(besitzer)) ? List.of() : funde(gesucht, vektor, genauer);
        return treffer(
                ich,
                gesucht,
                Stream.concat(funde.stream(), bevorzugt.stream()).distinct().toList(),
                bevorzugt.stream().map(Fund::dokument).collect(toSet()),
                passt,
                hoechstens);
    }

    /** Welche Absender oder Kategorien die Frage nennt. Die Hälfte der Wörter eines Namens genügt. */
    private Set<UUID> genannte(String tabelle, String frage) {
        return Set.copyOf(jdbc.sql("""
                        select n.id from %s n where (
                          select avg((to_tsvector('deutsch', :frage) @@ wort)::int)
                            from suchwoerter(regexp_replace(n.name, :ohne, ' ', 'gi')) wort) >= 0.5
                        """.formatted(tabelle))
                .param("frage", frage)
                .param("ohne", RECHTSFORMEN)
                .query(UUID.class)
                .list());
    }

    /** @param bevorzugt einige dieser Dokumente stehen vorn, auch wenn andere mehr Punkte haben */
    private List<Treffer> treffer(
            UUID ich, String gesucht, List<Fund> funde, Set<UUID> bevorzugt, Predicate<Fund> passt, int hoechstens) {
        List<Fund> beste = bewerte(funde)
                .sorted(Comparator.comparingDouble(Bewertet::punkte).reversed())
                .map(Bewertet::fund)
                .filter(passt)
                .toList();
        Map<UUID, List<Fund>> stellen = new LinkedHashMap<>();
        Stream.concat(
                        beste.stream()
                                .map(Fund::dokument)
                                .filter(bevorzugt::contains)
                                .distinct()
                                .limit(BEVORZUGT),
                        beste.stream().map(Fund::dokument))
                .distinct()
                .limit(hoechstens)
                .forEach(dokument -> stellen.put(dokument, new ArrayList<>()));
        for (Fund fund : beste) {
            List<Fund> bisher = stellen.get(fund.dokument());
            if (bisher != null && bisher.size() < STELLEN_JE_DOKUMENT) {
                bisher.add(fund);
            }
        }
        Map<UUID, List<Marke>> marken =
                marken(gesucht, stellen.values().stream().flatMap(List::stream).toList());
        Map<UUID, Dokument> gefunden =
                dokumente.finde(ich, stellen.keySet()).stream().collect(toMap(Dokument::id, Function.identity()));
        return stellen.entrySet().stream()
                .filter(eintrag -> gefunden.containsKey(eintrag.getKey()))
                .map(eintrag -> new Treffer(
                        gefunden.get(eintrag.getKey()),
                        eintrag.getValue().stream()
                                .map(fund -> new Stelle(fund.seite(), fund.text(), marken.get(fund.id())))
                                .toList()))
                .toList();
    }

    /**
     * Die Stellen eines Dokuments, die am besten zur Frage passen, die beste zuerst. Weitere als die beste
     * kommen nur dazu, wenn darin ein Wort der Frage steht.
     */
    public List<Fundstelle> fundstellen(UUID ich, long nummer, String frage) {
        UUID dokument = dokumente.finde(ich, nummer).id();
        String gesucht = pruefe(frage);
        Vektor vektor = modell.berechneFrage(gesucht).orElse(null);
        List<Fund> funde = bewerte(abschnitte(dokument, gesucht, vektor))
                .sorted(Comparator.comparingDouble(Bewertet::punkte).reversed())
                .map(Bewertet::fund)
                .limit(STELLEN_JE_DOKUMENT)
                .toList();
        Map<UUID, List<Marke>> marken = marken(gesucht, funde);
        return IntStream.range(0, funde.size())
                .filter(i -> !marken.get(funde.get(i).id()).isEmpty()
                        || i == 0 && funde.get(i).aehnlichkeit() != null)
                .mapToObj(i -> aufSeite(funde.get(i), marken.get(funde.get(i).id())))
                .toList();
    }

    private Fundstelle aufSeite(Fund fund, List<Marke> marken) {
        String seite = jdbc.sql("select text from seite where dokument_id = ? and nr = ?")
                .params(fund.dokument(), fund.seite())
                .query(String.class)
                .optional()
                .orElse("");
        int anfang = Math.max(0, seite.indexOf(fund.text()));
        return new Fundstelle(
                fund.seite(),
                anfang,
                anfang + fund.text().length(),
                marken.stream()
                        .map(marke -> new Marke(anfang + marke.anfang(), anfang + marke.ende()))
                        .toList());
    }

    /** Alle Abschnitte eines Dokuments mit denselben Angaben wie {@link #funde}. */
    private List<Fund> abschnitte(UUID dokument, String frage, @Nullable Vektor vektor) {
        return jdbc.sql(FUND + """
                          from abschnitt a where a.dokument_id = :dokument order by a.seite, a.nr
                        """)
                .param("frage", frage)
                .param("vektor", vektor == null ? null : Arrays.toString(vektor.werte()))
                .param("modell", vektor == null ? null : vektor.modell())
                .param("dokument", dokument)
                .query(Fund.class)
                .list();
    }

    /**
     * Wo in diesen Abschnitten Wörter der Frage stehen. PostgreSQL sucht sie, denn nur dort gelten dieselben
     * Regeln für Beugungen wie bei der Suche.
     */
    private Map<UUID, List<Marke>> marken(String frage, List<Fund> funde) {
        Map<UUID, List<Marke>> ergebnis = new HashMap<>();
        funde.forEach(fund -> ergebnis.put(fund.id(), List.of()));
        Map<UUID, String> texte = funde.stream().collect(toMap(Fund::id, Fund::text));
        jdbc.sql("""
                        select a.id, ts_headline('deutsch', a.text, wort.eines_davon,
                                 'HighlightAll=true, StartSel=' || :anfang || ', StopSel=' || :ende) as text
                          from abschnitt a,
                               (select string_agg(w::text, ' | ')::tsquery as eines_davon
                                  from suchwoerter(:frage) w) wort
                         where a.id = any (:ids) and wort.eines_davon is not null
                        """)
                .param("frage", frage)
                .param("anfang", String.valueOf(MARKE_ANFANG))
                .param("ende", String.valueOf(MARKE_ENDE))
                .param("ids", texte.keySet().toArray(UUID[]::new))
                .query(satz -> {
                    UUID id = satz.getObject("id", UUID.class);
                    ergebnis.put(id, liesMarken(texte.get(id), satz.getString("text")));
                });
        return ergebnis;
    }

    /** @return leer, wenn PostgreSQL am Text mehr geändert hat, als die Zeichen einzufügen */
    static List<Marke> liesMarken(String text, String markiert) {
        List<Marke> marken = new ArrayList<>();
        StringBuilder ohne = new StringBuilder();
        int anfang = 0;
        for (int i = 0; i < markiert.length(); i++) {
            switch (markiert.charAt(i)) {
                case MARKE_ANFANG -> anfang = ohne.length();
                case MARKE_ENDE -> marken.add(new Marke(anfang, ohne.length()));
                default -> ohne.append(markiert.charAt(i));
            }
        }
        return ohne.toString().equals(text) ? List.copyOf(marken) : List.of();
    }

    private static String pruefe(String frage) {
        if (frage.isBlank()) {
            throw abgelehnt(Text.von("suche.fehler.leer"));
        }
        if (frage.length() > ZEICHEN_HOECHSTENS) {
            throw abgelehnt(Text.von("suche.fehler.zuLang", "hoechstens", ZEICHEN_HOECHSTENS));
        }
        // In PostgreSQL lässt sich dieses Zeichen nicht darstellen.
        return frage.replace('\0', ' ');
    }

    /**
     * Was über den Wortlaut gefunden ist, bekommt auch seine Ähnlichkeit und umgekehrt. Bei gleichen
     * Punkten bleibt es bei der Reihenfolge hier, also stehen neuere Dokumente vorn.
     */
    private List<Fund> funde(String frage, @Nullable Vektor vektor, Filter filter) {
        return jdbc.sql("""
                        with wortlaut as (
                          select abschnitt_id as id
                            from suche_wortlaut(:frage, :besitzer, :jahre, :arten, :kategorien, :absender, :anzahl)),
                        bedeutung as (
                          select abschnitt_id as id
                            from suche_bedeutung(
                              cast(:vektor as vector), :modell, :besitzer, :jahre, :arten, :kategorien, :absender,
                              :anzahl))
                        """ + FUND + """
                          from (select id from wortlaut union select id from bedeutung) f
                          join abschnitt a using (id)
                          join dokument d on d.id = a.dokument_id
                         order by d.nummer desc, a.seite, a.nr
                        """)
                .param("frage", frage)
                .param("vektor", vektor == null ? null : Arrays.toString(vektor.werte()))
                .param("modell", vektor == null ? null : vektor.modell())
                .param("besitzer", filter.besitzer().toArray(UUID[]::new))
                .param("jahre", filter.jahre().toArray(Integer[]::new))
                .param("arten", filter.arten().toArray(UUID[]::new))
                .param("kategorien", filter.kategorien().toArray(UUID[]::new))
                .param("absender", filter.absender().toArray(UUID[]::new))
                .param("anzahl", ABSCHNITTE)
                .query(Fund.class)
                .list();
    }

    /** Fehlt der Vektor noch, gilt der Abschnitt als so unähnlich wie der unähnlichste andere. */
    private static Stream<Bewertet> bewerte(List<Fund> funde) {
        double geringste = funde.stream()
                .map(Fund::aehnlichkeit)
                .flatMap(Stream::ofNullable)
                .min(Comparator.naturalOrder())
                .orElse(0.0);
        return funde.stream()
                .map(fund -> new Bewertet(
                        fund,
                        (fund.aehnlichkeit() == null ? geringste : fund.aehnlichkeit())
                                + GEWICHT_WORTLAUT * fund.wortlaut()));
    }

    private static Abgelehnt abgelehnt(Text text) {
        return new Abgelehnt(HttpStatus.BAD_REQUEST, text);
    }
}
