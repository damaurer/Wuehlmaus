package io.github.damaurer.wuehlmaus.texte;

import io.github.damaurer.wuehlmaus.ablage.Pruefsumme;
import io.github.damaurer.wuehlmaus.dokumente.Dokumentaufnahme;
import io.github.damaurer.wuehlmaus.dokumente.NotizGespeichert;
import io.github.damaurer.wuehlmaus.texte.Erkennung.Wortlage;
import io.github.damaurer.wuehlmaus.texte.Lesung.Gewinnung;
import io.github.damaurer.wuehlmaus.texte.Lesung.Seite;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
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
    private final ERechnungen rechnungen;
    private final Kontoexporte kontoexporte;
    private final Dokumentaufnahme aufnahme;
    private final ApplicationEventPublisher ereignisse;

    Texte(
            JdbcClient jdbc,
            JdbcTemplate schuebe,
            ERechnungen rechnungen,
            Kontoexporte kontoexporte,
            Dokumentaufnahme aufnahme,
            ApplicationEventPublisher ereignisse) {
        this.jdbc = jdbc;
        this.schuebe = schuebe;
        this.rechnungen = rechnungen;
        this.kontoexporte = kontoexporte;
        this.aufnahme = aufnahme;
        this.ereignisse = ereignisse;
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
        sperre(dokument);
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
        if (lesung.rechnung() != null) {
            rechnungen.speichere(dokument, lesung.rechnung());
        }
        if (lesung.kontoexport() == null) {
            kontoexporte.entferne(dokument);
        } else {
            kontoexporte.speichere(dokument, lesung.kontoexport());
        }
        jdbc.sql("delete from vorschau where dokument_id = ?").param(dokument).update();
        if (lesung.vorschau() != null) {
            jdbc.sql("insert into vorschau (dokument_id, jpeg) values (?, ?)")
                    .params(dokument, lesung.vorschau())
                    .update();
        }
        if (lesung.mime() != null) {
            aufnahme.setzeMime(dokument, inhalt, lesung.mime());
        }
        aufnahme.setzeUnlesbar(dokument, ohneText(dokument));
        ereignisse.publishEvent(new TextGelesen(dokument));
    }

    /**
     * Eine Notiz besteht aus einer Seite. Einen Eintrag in {@code textstand} bekommt sie nicht, denn da ist keine Datei
     * zu lesen. Deshalb ordnet sie auch niemand ein, und Fakten sucht niemand darin.
     */
    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    void beiNotiz(NotizGespeichert notiz) {
        sperre(notiz.dokument());
        ersetzeSeiten(notiz.dokument(), List.of(new Seite(notiz.text(), Gewinnung.STRUKTUR, List.of())));
        ereignisse.publishEvent(new TextGelesen(notiz.dokument()));
    }

    /** Seiten, die ein Bild sind und deren Text noch niemand erkannt hat, der Reihe nach. */
    List<Integer> wartendeSeiten(UUID dokument) {
        return jdbc.sql("select nr from seite where dokument_id = ? and gewinnung is null order by nr")
                .param(dokument)
                .query(Integer.class)
                .list();
    }

    /** Trägt den Text wartender Seiten nach. Ist das Dokument inzwischen neu gelesen, ändert sich nichts. */
    @Transactional(propagation = Propagation.MANDATORY)
    void speichereErkannte(UUID dokument, Pruefsumme inhalt, Map<Integer, Erkennung> seiten) {
        sperre(dokument);
        boolean gilt = jdbc.sql(
                        "select exists (select from textstand where dokument_id = ? and sha256 = decode(?, 'hex'))")
                .params(dokument, inhalt.sha256())
                .query(Boolean.class)
                .single();
        if (!gilt) {
            return;
        }
        if (seiten.containsKey(1) && wartendeSeiten(dokument).contains(1)) {
            dreheVorschau(dokument, seiten.get(1).drehung());
        }
        List<Object[]> zeilen = new ArrayList<>();
        seiten.forEach((nr, erkannt) -> zeilen.add(new Object[] {
            erkannt.text(),
            erkannt.guete(),
            erkannt.unsicher(),
            erkannt.drehung(),
            json(erkannt.woerter()),
            dokument,
            nr
        }));
        schuebe.batchUpdate("""
                update seite set gewinnung = 'texterkennung', text = ?, guete = ?, unsicher = ?, drehung = ?,
                                 woerter = ?::jsonb
                 where dokument_id = ? and nr = ? and gewinnung is null
                """, zeilen);
        aufnahme.setzeUnlesbar(dokument, ohneText(dokument));
        ereignisse.publishEvent(new TextGelesen(dokument));
    }

    /**
     * Danach gilt das Dokument als noch nicht gelesen.
     *
     * @return {@code false}, wenn es das schon war
     */
    boolean verwirfStand(UUID dokument) {
        return jdbc.sql("delete from textstand where dokument_id = ?")
                        .param(dokument)
                        .update()
                == 1;
    }

    /** Auch auf keiner Seite, die noch wartet, kann Text dazukommen. */
    private boolean ohneText(UUID dokument) {
        return jdbc.sql("""
                        select not exists (select from seite
                                            where dokument_id = ? and (gewinnung is null or text ~ '\\S'))
                        """).param(dokument).query(Boolean.class).single();
    }

    /** Wo auf der ersten Seite oben ist, steht erst nach der Texterkennung fest. */
    private void dreheVorschau(UUID dokument, int drehung) {
        if (drehung == 0) {
            return;
        }
        jdbc.sql("select jpeg from vorschau where dokument_id = ?")
                .param(dokument)
                .query(byte[].class)
                .optional()
                .map(jpeg -> Seitenbild.dreheJpeg(jpeg, drehung))
                .ifPresent(jpeg -> jdbc.sql("update vorschau set jpeg = ? where dokument_id = ?")
                        .params(jpeg, dokument)
                        .update());
    }

    /** Hält zwei Lesungen desselben Dokuments auseinander, sonst könnte die ältere gewinnen. */
    private void sperre(UUID dokument) {
        jdbc.sql("select from dokument where id = ? for no key update")
                .param(dokument)
                .query((satz, zeile) -> true)
                .optional();
    }

    /** Nur Zahlen, deshalb ohne Bibliothek */
    private static String json(List<Wortlage> woerter) {
        return woerter.stream()
                .map(w -> "[%d,%d,%d,%d,%d,%d,%d]"
                        .formatted(w.anfang(), w.ende(), w.links(), w.oben(), w.rechts(), w.unten(), w.sicherheit()))
                .collect(Collectors.joining(",", "[", "]"));
    }

    private void ersetzeSeiten(UUID dokument, List<Seite> seiten) {
        jdbc.sql("delete from seite where dokument_id = ?").param(dokument).update();
        List<Object[]> zeilen = new ArrayList<>();
        for (Seite seite : seiten) {
            zeilen.add(new Object[] {
                dokument,
                zeilen.size() + 1,
                seite.text(),
                klein(seite.gewinnung()),
                seite.gewinnung() == Gewinnung.TEXTEBENE || seite.gewinnung() == Gewinnung.TEXTEBENE_SCAN
                        ? json(seite.woerter())
                        : null
            });
        }
        schuebe.batchUpdate(
                "insert into seite (dokument_id, nr, text, gewinnung, woerter) values (?, ?, ?, ?, ?::jsonb)", zeilen);
    }

    private static @Nullable String klein(@Nullable Enum<?> wert) {
        return wert == null ? null : wert.name().toLowerCase(Locale.ROOT);
    }
}
