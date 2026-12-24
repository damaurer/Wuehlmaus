package io.github.damaurer.wuehlmaus.suche;

import io.github.damaurer.wuehlmaus.modelle.EingebautesModell;
import io.github.damaurer.wuehlmaus.modelle.EingebautesModell.Vektor;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Findet zu einem Dokument ähnliche, deren Ordner ein Mensch bestätigt oder gewählt hat. Nur mit
 * {@code Zugriff.alsDienst}: Die Rechte einer Person spielen hier keine Rolle.
 */
@Component
public class Bestaetigte {

    /**
     * Darunter gehören ähnliche Dokumente zu oft in verschiedene Kategorien. Von den Testdokumenten hatte das
     * ähnlichste ab hier in 66 von 68 Fällen dieselbe, siehe docs/messungen/einordnung.md.
     */
    private static final double AEHNLICH_AB = 0.8;

    private static final int HOECHSTENS = 10;

    /**
     * @param besitzer fehlt bei gemeinsamen
     * @param aehnlichkeit 1 heißt gleich
     */
    public record Aehnliches(@Nullable UUID besitzer, UUID kategorie, double aehnlichkeit) {}

    private final JdbcClient jdbc;
    private final EingebautesModell modell;

    Bestaetigte(JdbcClient jdbc, EingebautesModell modell) {
        this.jdbc = jdbc;
        this.modell = modell;
    }

    /**
     * Verglichen wird der Anfang. Ohne eingebautes Modell gibt es keine.
     *
     * <p>Einzeln beschränkte Dokumente zählen nicht mit: Sonst verriete die Einordnung eines anderen, dass es
     * sie gibt. Bei beschränkten Ordnern ist das unnötig, was ihnen ähnelt, landet auch darin.
     *
     * <p>Hat jemand eine Regel zu diesem Absender abgeschaltet, zählen auch ihre Vorbilder nicht. Sonst käme das
     * nächste Dokument trotzdem dorthin.
     *
     * @return das ähnlichste zuerst
     */
    public List<Aehnliches> zu(UUID dokument, String anfang) {
        boolean gibtEs = jdbc.sql("select exists (select from zuordnung where zustand in ('bestaetigt', 'geaendert'))")
                .query(Boolean.class)
                .single();
        List<String> abschnitte = gibtEs ? Zerlegung.zerlege(anfang) : List.of();
        if (abschnitte.isEmpty()) {
            return List.of();
        }
        Vektor vektor = modell.berechneFrage(abschnitte.getFirst()).orElse(null);
        if (vektor == null) {
            return List.of();
        }
        return jdbc.sql("""
                        select besitzer, kategorie_id as kategorie, aehnlichkeit from (
                          select (select b.person_id from dokument_besitzer b where b.dokument_id = d.id limit 1) as besitzer,
                                 d.kategorie_id, 1 - (a.vektor <=> cast(:vektor as vector)) as aehnlichkeit
                            from zuordnung z
                            join dokument d on d.id = z.dokument_id
                            join abschnitt a on a.dokument_id = d.id and a.nr = 1 and a.vektor_modell = :modell
                             and a.seite = (select min(e.seite) from abschnitt e where e.dokument_id = d.id)
                           where z.zustand in ('bestaetigt', 'geaendert') and d.id <> :dokument
                             and d.kategorie_id is not null and not d.beschraenkt_selbst
                             and not exists (
                               select from einordnungsregel r
                                where r.absender_id = d.absender_id and not r.aktiv
                                  and (r.dokumenttyp_id is null or r.dokumenttyp_id = d.dokumenttyp_id))) v
                         where aehnlichkeit >= :ab order by aehnlichkeit desc limit :hoechstens
                        """)
                .param("vektor", Arrays.toString(vektor.werte()))
                .param("modell", vektor.modell())
                .param("dokument", dokument)
                .param("ab", AEHNLICH_AB)
                .param("hoechstens", HOECHSTENS)
                .query(Aehnliches.class)
                .list();
    }
}
