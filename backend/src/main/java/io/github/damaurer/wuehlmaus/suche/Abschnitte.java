package io.github.damaurer.wuehlmaus.suche;

import io.github.damaurer.wuehlmaus.modelle.EingebautesModell.Vektor;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.OptionalInt;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Die Abschnitte in der Datenbank. */
@Component
class Abschnitte {

    private static final int SEITEN_JE_SCHRITT = 50;

    record Abschnitt(UUID id, String text, boolean altbestand) {}

    private record Seite(int nr, String text) {}

    private final JdbcClient jdbc;
    private final JdbcTemplate schuebe;

    Abschnitte(JdbcClient jdbc, JdbcTemplate schuebe) {
        this.jdbc = jdbc;
        this.schuebe = schuebe;
    }

    /**
     * Teilt die nächsten Seiten auf, die Text und noch keine Abschnitte haben.
     *
     * @param nach nur Seiten nach dieser
     * @return die letzte aufgeteilte Seite, leer, wenn keine mehr übrig ist
     */
    @Transactional
    public OptionalInt bilde(UUID dokument, int nach) {
        // Dieselbe Sperre wie beim Speichern des Textes. Sonst könnte er sich gerade ändern.
        boolean altbestand = jdbc.sql("select altbestand from dokument where id = ? for no key update")
                .param(dokument)
                .query(Boolean.class)
                .optional()
                .orElse(false);
        List<Seite> seiten = jdbc.sql("""
                        select nr, text from seite s
                         where dokument_id = ? and nr > ? and text <> '' and not exists (
                           select from abschnitt a where a.dokument_id = s.dokument_id and a.seite = s.nr)
                         order by nr limit ?
                        """)
                .params(dokument, nach, SEITEN_JE_SCHRITT)
                .query(Seite.class)
                .list();
        List<Object[]> zeilen = new ArrayList<>();
        for (Seite seite : seiten) {
            int nr = 1;
            for (String text : Zerlegung.zerlege(seite.text())) {
                zeilen.add(new Object[] {dokument, seite.nr(), nr++, text, altbestand});
            }
        }
        schuebe.batchUpdate(
                "insert into abschnitt (dokument_id, seite, nr, text, altbestand) values (?, ?, ?, ?, ?)", zeilen);
        return seiten.isEmpty()
                ? OptionalInt.empty()
                : OptionalInt.of(seiten.getLast().nr());
    }

    /** Abschnitte ohne Vektor dieses Modells. Solche ganz ohne kommen zuerst, davon neue Dokumente vor dem Altbestand. */
    List<Abschnitt> ohneVektor(String modell, int hoechstens) {
        // Drei Bereiche statt "is distinct from", damit der Index hilft.
        return jdbc.sql("""
                        (select id, text, altbestand from abschnitt where vektor_modell is null
                          order by vektor_modell, altbestand, seite, nr limit :anzahl)
                        union all
                        (select id, text, altbestand from abschnitt where vektor_modell < :modell
                          order by vektor_modell, altbestand, seite, nr limit :anzahl)
                        union all
                        (select id, text, altbestand from abschnitt where vektor_modell > :modell
                          order by vektor_modell, altbestand, seite, nr limit :anzahl)
                        limit :anzahl
                        """)
                .param("modell", modell)
                .param("anzahl", hoechstens)
                .query(Abschnitt.class)
                .list();
    }

    void speichere(UUID abschnitt, Vektor vektor) {
        jdbc.sql("update abschnitt set vektor = ?::vector, vektor_modell = ? where id = ?")
                .params(Arrays.toString(vektor.werte()), vektor.modell(), abschnitt)
                .update();
    }

    /** Gilt als erledigt, bis ein anderes Modell kommt. Die Suche nach dem Wortlaut findet ihn trotzdem. */
    void vermerkeOhneVektor(UUID abschnitt, String modell) {
        jdbc.sql("update abschnitt set vektor = null, vektor_modell = ? where id = ?")
                .params(modell, abschnitt)
                .update();
    }
}
