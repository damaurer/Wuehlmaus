package io.github.damaurer.wuehlmaus.suche;

import static java.util.stream.Collectors.toMap;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.modelle.EingebautesModell;
import io.github.damaurer.wuehlmaus.modelle.EingebautesModell.Vektor;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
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

    private static final int DOKUMENTE = 20;
    private static final int STELLEN_JE_DOKUMENT = 3;

    /**
     * Leere Angaben schränken nicht ein.
     *
     * @param besitzer nur Dokumente dieser Person samt den gemeinsamen
     * @param jahr dem das Dokument zugeordnet ist
     */
    public record Filter(
            @Nullable UUID besitzer,
            @Nullable Integer jahr,
            @Nullable UUID art,
            @Nullable UUID absender) {}

    /** @param text ein Abschnitt, genau so steht er auf der Seite */
    public record Stelle(int seite, String text) {}

    /** @param stellen die besten zuerst */
    public record Treffer(Dokument dokument, List<Stelle> stellen) {}

    /**
     * @param nurWortlaut das eingebaute Modell war nicht bereit, Umschreibungen fehlen deshalb
     * @param treffer die besten zuerst
     */
    public record Suchergebnis(boolean nurWortlaut, List<Treffer> treffer) {}

    /** @param aehnlichkeit fehlt, solange es für den Abschnitt keinen Vektor gibt */
    private record Fund(
            UUID dokument, int seite, String text, @Nullable Double aehnlichkeit, double wortlaut) {}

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
        if (frage.isBlank()) {
            throw abgelehnt("Gib ein, wonach du suchst.");
        }
        if (frage.length() > ZEICHEN_HOECHSTENS) {
            throw abgelehnt("Gib höchstens " + ZEICHEN_HOECHSTENS + " Zeichen ein.");
        }
        // In PostgreSQL lässt sich dieses Zeichen nicht darstellen.
        String gesucht = frage.replace('\0', ' ');
        Optional<Vektor> vektor = modell.berechneFrage(gesucht);
        Map<UUID, List<Stelle>> stellen = new LinkedHashMap<>();
        bewerte(funde(gesucht, vektor.orElse(null), filter))
                .sorted(Comparator.comparingDouble(Bewertet::punkte).reversed())
                .map(Bewertet::fund)
                .forEach(fund -> {
                    if (stellen.size() < DOKUMENTE || stellen.containsKey(fund.dokument())) {
                        List<Stelle> bisher = stellen.computeIfAbsent(fund.dokument(), id -> new ArrayList<>());
                        if (bisher.size() < STELLEN_JE_DOKUMENT) {
                            bisher.add(new Stelle(fund.seite(), fund.text()));
                        }
                    }
                });
        Map<UUID, Dokument> gefunden =
                dokumente.finde(ich, stellen.keySet()).stream().collect(toMap(Dokument::id, Function.identity()));
        return new Suchergebnis(
                vektor.isEmpty(),
                stellen.entrySet().stream()
                        .filter(eintrag -> gefunden.containsKey(eintrag.getKey()))
                        .map(eintrag -> new Treffer(gefunden.get(eintrag.getKey()), eintrag.getValue()))
                        .toList());
    }

    /**
     * Was über den Wortlaut gefunden ist, bekommt auch seine Ähnlichkeit und umgekehrt. Bei gleichen
     * Punkten bleibt es bei der Reihenfolge hier, also stehen neuere Dokumente vorn.
     */
    private List<Fund> funde(String frage, @Nullable Vektor vektor, Filter filter) {
        return jdbc.sql("""
                        with wortlaut as (
                          select abschnitt_id as id
                            from suche_wortlaut(:frage, :besitzer, :jahr, :art, :absender, :anzahl)),
                        bedeutung as (
                          select abschnitt_id as id
                            from suche_bedeutung(
                              cast(:vektor as vector), :modell, :besitzer, :jahr, :art, :absender, :anzahl))
                        select a.dokument_id as dokument, a.seite, a.text,
                               case when a.vektor_modell = :modell
                                    then 1 - (a.vektor <=> cast(:vektor as vector)) end as aehnlichkeit,
                               coalesce((select avg((a.volltext @@ wort)::int) from suchwoerter(:frage) wort), 0)
                                 as wortlaut
                          from (select id from wortlaut union select id from bedeutung) f
                          join abschnitt a using (id)
                          join dokument d on d.id = a.dokument_id
                         order by d.nummer desc, a.seite, a.nr
                        """)
                .param("frage", frage)
                .param("vektor", vektor == null ? null : Arrays.toString(vektor.werte()))
                .param("modell", vektor == null ? null : vektor.modell())
                .param("besitzer", filter.besitzer())
                .param("jahr", filter.jahr())
                .param("art", filter.art())
                .param("absender", filter.absender())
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

    private static Abgelehnt abgelehnt(String text) {
        return new Abgelehnt(HttpStatus.BAD_REQUEST, "Suche nicht möglich", text);
    }
}
