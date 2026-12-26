package io.github.damaurer.wuehlmaus.fakten;

import io.github.damaurer.wuehlmaus.fakten.Fakt.Zugehoerigkeit;
import java.sql.Types;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Die Fakten in der Datenbank. Nur mit {@code Zugriff.alsDienst}. */
@Component
class Fakten {

    /** @param fassung ändert sich, sobald das Dokument neu gelesen wird */
    record Text(String fassung, List<Seite> seiten) {}

    /** Steht auch in V26__fakt.sql. */
    private static final String FASSUNG = "(extract(epoch from gelesen_am) * 1000000)::bigint::text";

    private final JdbcClient jdbc;
    private final ApplicationEventPublisher ereignisse;

    Fakten(JdbcClient jdbc, ApplicationEventPublisher ereignisse) {
        this.jdbc = jdbc;
        this.ereignisse = ereignisse;
    }

    /** Leer, solange nicht der ganze Text feststeht oder wenn es keinen gibt. */
    Optional<String> fassung(UUID dokument) {
        return jdbc.sql("select " + FASSUNG + """
                         from textstand t where t.dokument_id = :dokument
                           and exists (select from seite s where s.dokument_id = :dokument and s.text ~ '\\S')
                           and not exists (select from seite s where s.dokument_id = :dokument and s.gewinnung is null)
                        """)
                .param("dokument", dokument)
                .query(String.class)
                .optional();
    }

    /** Leer, wenn es diese Fassung nicht mehr gibt. */
    Optional<List<Seite>> seiten(UUID dokument, String fassung) {
        List<Seite> seiten = jdbc.sql("select nr, text from seite where dokument_id = ? and text ~ '\\S' order by nr")
                .param(dokument)
                .query(Seite.class)
                .list();
        return fassung(dokument).filter(fassung::equals).map(gleiche -> seiten);
    }

    /**
     * Speichert, was es noch nicht gibt. Wem eine Nummer gehört, entscheidet die erste Angabe dazu. Hat jemand das Dokument inzwischen neu gelesen, passiert nichts.
     *
     * @return ob es noch diese Fassung ist
     */
    @Transactional(propagation = Propagation.MANDATORY)
    boolean speichere(UUID dokument, String fassung, List<Fakt> fakten, Map<Fakt, Zugehoerigkeit> zugehoerigkeit) {
        // Dieselbe Sperre wie beim Speichern des Textes. Sonst könnte er sich gerade ändern.
        jdbc.sql("select from dokument where id = ? for no key update")
                .param(dokument)
                .query((satz, zeile) -> true)
                .optional();
        if (!fassung(dokument).equals(Optional.of(fassung))) {
            return false;
        }
        fakten.forEach(fakt -> speichere(dokument, fakt, !zugehoerigkeit.containsKey(fakt)));
        zugehoerigkeit.forEach((nummer, wem) -> jdbc.sql("""
                        update fakt set fremd = ?, person_id = cast(? as uuid)
                         where dokument_id = ? and art = ? and vergleichswert = ? and fremd is null
                        """)
                .params(wem.fremd(), wem.person(), dokument, nummer.art().gespeichert(), nummer.vergleichswert())
                .update());
        ereignisse.publishEvent(new FaktenGelesen(dokument));
        return true;
    }

    /**
     * Der Wert muss an dieser Stelle im Text stehen, sonst scheitert der ganze Auftrag.
     *
     * @param ohneAngabe niemand hat gesagt, wem er gehört
     */
    private void speichere(UUID dokument, Fakt fakt, boolean ohneAngabe) {
        String text = jdbc.sql("select text from seite where dokument_id = ? and nr = ?")
                .params(dokument, fakt.seite())
                .query(String.class)
                .single();
        if (!text.startsWith(fakt.wert(), fakt.anfang())
                || fakt.ende() - fakt.anfang() != fakt.wert().length()) {
            throw new IllegalStateException("Ein Wert steht nicht an seiner Fundstelle");
        }
        jdbc.sql("""
                        insert into fakt (dokument_id, seite, anfang, ende, art, bezeichnung, wert, vergleichswert, pruefung,
                                          fremd, gueltig_ab, gueltig_bis)
                        select s.dokument_id, s.nr, :anfang, :ende, :art, :bezeichnung, :wert, :vergleichswert,
                               case when :pruefzifferStimmt then 'pruefziffer'
                                    when not :mitPruefziffer and s.gewinnung in ('textebene', 'struktur') then 'text'
                                    else 'offen' end,
                               :fremd, :ab, :bis
                          from seite s where s.dokument_id = :dokument and s.nr = :seite
                        on conflict do nothing
                        """)
                .param("dokument", dokument)
                .param("seite", fakt.seite())
                .param("anfang", fakt.anfang())
                .param("ende", fakt.ende())
                .param("art", fakt.art().gespeichert())
                .param("bezeichnung", fakt.bezeichnung(), Types.VARCHAR)
                .param("wert", fakt.wert())
                .param("vergleichswert", fakt.vergleichswert())
                .param("pruefzifferStimmt", fakt.pruefzifferStimmt())
                .param("mitPruefziffer", fakt.art().mitPruefziffer())
                .param("fremd", ohneAngabe && !fakt.art().ausMuster() ? false : null, Types.BOOLEAN)
                .param("ab", fakt.gueltigAb(), Types.DATE)
                .param("bis", fakt.gueltigBis(), Types.DATE)
                .update();
    }
}
