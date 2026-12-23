package io.github.damaurer.wuehlmaus.texte;

import io.github.damaurer.wuehlmaus.ablage.Pruefsumme;
import io.github.damaurer.wuehlmaus.dokumente.Dokumentaufnahme;
import io.github.damaurer.wuehlmaus.texte.Lesung.Seite;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Der gelesene Text in der Datenbank. */
@Component
class Texte {

    private final JdbcClient jdbc;
    private final JdbcTemplate schuebe;
    private final Dokumentaufnahme aufnahme;

    Texte(JdbcClient jdbc, JdbcTemplate schuebe, Dokumentaufnahme aufnahme) {
        this.jdbc = jdbc;
        this.schuebe = schuebe;
        this.aufnahme = aufnahme;
    }

    /** Ob der jetzige Inhalt des Dokuments schon gelesen ist, mit welchem Ergebnis auch immer. */
    boolean aktuell(UUID dokument) {
        return jdbc.sql("""
                        select exists (select from textstand t join datei d using (dokument_id, sha256)
                                        where t.dokument_id = ?)
                        """).param(dokument).query(Boolean.class).single();
    }

    /** Ersetzt, was es vorher gab. Hat das Dokument inzwischen einen anderen Inhalt, ändert sich nichts. */
    @Transactional(propagation = Propagation.MANDATORY)
    void speichere(UUID dokument, Pruefsumme inhalt, Lesung lesung) {
        // Die Sperre hält zwei Lesungen desselben Dokuments auseinander, sonst könnte die ältere gewinnen.
        jdbc.sql("select from dokument where id = ? for no key update")
                .param(dokument)
                .query((satz, zeile) -> true)
                .optional();
        boolean gilt = jdbc.sql("select exists (select from datei where dokument_id = ? and sha256 = decode(?, 'hex'))")
                .params(dokument, inhalt.sha256())
                .query(Boolean.class)
                .single();
        if (!gilt) {
            return;
        }
        jdbc.sql("""
                        insert into textstand (dokument_id, sha256, ergebnis, unvollstaendig)
                        values (?, decode(?, 'hex'), ?, ?)
                        on conflict (dokument_id) do update
                          set sha256 = excluded.sha256, ergebnis = excluded.ergebnis,
                              unvollstaendig = excluded.unvollstaendig, gelesen_am = now()
                        """)
                .params(dokument, inhalt.sha256(), klein(lesung.ergebnis()), lesung.unvollstaendig())
                .update();
        ersetzeSeiten(dokument, lesung.seiten());
        jdbc.sql("delete from vorschau where dokument_id = ?").param(dokument).update();
        if (lesung.vorschau() != null) {
            jdbc.sql("insert into vorschau (dokument_id, jpeg) values (?, ?)")
                    .params(dokument, lesung.vorschau())
                    .update();
        }
        if (lesung.mime() != null) {
            aufnahme.setzeMime(dokument, inhalt, lesung.mime());
        }
    }

    private void ersetzeSeiten(UUID dokument, List<Seite> seiten) {
        jdbc.sql("delete from seite where dokument_id = ?").param(dokument).update();
        List<Object[]> zeilen = new ArrayList<>();
        for (Seite seite : seiten) {
            zeilen.add(new Object[] {dokument, zeilen.size() + 1, seite.text(), klein(seite.gewinnung())});
        }
        schuebe.batchUpdate("insert into seite (dokument_id, nr, text, gewinnung) values (?, ?, ?, ?)", zeilen);
    }

    private static @Nullable String klein(@Nullable Enum<?> wert) {
        return wert == null ? null : wert.name().toLowerCase(Locale.ROOT);
    }
}
