package io.github.damaurer.wuehlmaus.dokumente;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Findet Dokumente, die vermutlich dasselbe sind, etwa ein zweiter Scan oder der Scan zu einem PDF. Das ist
 * nur ein Hinweis, zusammengeführt wird nie etwas.
 *
 * <p>Rechnungen aus zwei Monaten haben fast dieselben Wörter, Gehaltsabrechnungen auch fast dieselben
 * Zahlen. Deshalb muss vor allem das Datum des Dokuments gleich sein.
 */
@Component
public class Aehnliche {

    /** Bei der Texterkennung bleibt auch auf schlechten Scans mehr übrig. */
    private static final double WOERTER_MINDESTENS = 0.6;

    /** Verschiedene Dokumente vom selben Tag kommen im Testsatz auf höchstens 0,35. */
    private static final double ZAHLEN_MINDESTENS = 0.7;

    private static final int ZEICHEN_HOECHSTENS = 20_000;
    private static final int KANDIDATEN_HOECHSTENS = 50;

    private static final Pattern WORT = Pattern.compile("\\p{L}{4,}");
    private static final Pattern ZAHL = Pattern.compile("\\d(?:[\\d.,/ -]*\\d)?");

    public record Aehnliches(long nummer, String titel) {}

    private record Kandidat(long nummer, String titel, String text) {}

    private record Merkmale(Set<String> woerter, Set<String> zahlen) {}

    private final JdbcClient jdbc;

    Aehnliche(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Nur solche, die die Person sehen darf. Ohne Text oder ohne Datum gibt es keine. */
    List<Aehnliches> zu(UUID ich, UUID dokument) {
        List<Kandidat> kandidaten = jdbc.sql("""
                        select d.nummer, d.titel, t.text
                          from dokument selbst join dokument d on d.datum = selbst.datum and d.id <> selbst.id
                          cross join lateral (
                            select left(string_agg(s.text, ' ' order by s.nr), :zeichen) as text
                              from seite s where s.dokument_id = d.id) t
                         where selbst.id = :dokument and t.text is not null and
                        """ + Dokumente.SICHTBAR + """
                         order by d.absender_id is distinct from selbst.absender_id, d.nummer limit :hoechstens
                        """)
                .param("dokument", dokument)
                .param("ich", ich)
                .param("zeichen", ZEICHEN_HOECHSTENS)
                .param("hoechstens", KANDIDATEN_HOECHSTENS)
                .query(Kandidat.class)
                .list();
        if (kandidaten.isEmpty()) {
            return List.of();
        }
        String text = jdbc.sql("""
                        select coalesce(left(string_agg(text, ' ' order by nr), ?), '') from seite where dokument_id = ?
                        """)
                .params(ZEICHEN_HOECHSTENS, dokument)
                .query(String.class)
                .single();
        return kandidaten.stream()
                .filter(kandidat -> vermutlichDasselbe(text, kandidat.text()))
                .map(kandidat -> new Aehnliches(kandidat.nummer(), kandidat.titel()))
                .toList();
    }

    /** Nur nach dem Text. Für sich allein genügt das nicht, siehe oben. */
    static boolean vermutlichDasselbe(String einer, String anderer) {
        Merkmale eine = merkmale(einer);
        Merkmale andere = merkmale(anderer);
        return gemeinsam(eine.woerter(), andere.woerter()) >= WOERTER_MINDESTENS
                && gemeinsam(eine.zahlen(), andere.zahlen()) >= ZAHLEN_MINDESTENS;
    }

    private static Merkmale merkmale(String text) {
        return new Merkmale(
                WORT.matcher(text.toLowerCase(Locale.ROOT))
                        .results()
                        .map(wort -> wort.group())
                        .collect(Collectors.toSet()),
                ZAHL.matcher(text)
                        .results()
                        .map(zahl -> zahl.group().replaceAll("\\D", ""))
                        .filter(ziffern -> ziffern.length() >= 3)
                        .collect(Collectors.toSet()));
    }

    private static double gemeinsam(Set<String> eine, Set<String> andere) {
        Set<String> beide = new HashSet<>(eine);
        beide.retainAll(andere);
        return (double) beide.size() / Math.max(1, Math.max(eine.size(), andere.size()));
    }
}
