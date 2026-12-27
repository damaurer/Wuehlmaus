package io.github.damaurer.wuehlmaus.formulare;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.formulare.Formulare.Formular;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Feldart;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Formularfeld;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Wohin eine Person auf einem Scan oder Foto Felder geschoben hat, und wo sie selbst Text oder ihre Unterschrift ergänzt hat,
 * in der Tabelle {@code formularstelle}. Die Unterschrift lässt sich auf jedes PDF setzen, denn oft ist dort nur eine Linie
 * gedruckt. Es gelten die Rechte des Aufrufers.
 */
@Component
class Formularstellen {

    private record Platz(int seite, List<Integer> lage, boolean unterschrift) {}

    /** Bis dahin zählen die Felder, die die App gefunden hat, siehe {@link Formularinhalt#FELDER_HOECHSTENS}. */
    private static final int GEFUNDENE = 1_000;

    private static final int EIGENE_HOECHSTENS = 100;

    private static final int GANZ = 10_000;

    /** So groß muss ein Feld sein, damit noch Schrift hineinpasst und es sich anfassen lässt. */
    private static final int BREITE_MINDESTENS = 100;

    private static final int HOEHE_MINDESTENS = 50;

    private final JdbcClient jdbc;

    Formularstellen(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Ob die Person das Feld selbst ergänzt hat. */
    static boolean istEigenes(int nr) {
        return nr > GEFUNDENE;
    }

    /** Dasselbe Formular, wie diese Person es sich zurechtgelegt hat. */
    Formular setzeEin(UUID ich, Formular formular) {
        Formularinhalt inhalt = formular.inhalt();
        Map<Integer, Platz> plaetze = zu(ich, formular);
        if (plaetze.isEmpty()) {
            return formular;
        }
        List<Formularfeld> felder = new ArrayList<>();
        for (Formularfeld feld : inhalt.felder()) {
            Platz platz = plaetze.get(feld.nr());
            felder.add(
                    platz == null
                            ? feld
                            : new Formularfeld(
                                    feld.nr(),
                                    platz.seite(),
                                    feld.art(),
                                    feld.beschriftung(),
                                    feld.eingetragen(),
                                    feld.laenge(),
                                    feld.optionen(),
                                    feld.mehrzeilig(),
                                    platz.lage()));
        }
        plaetze.forEach((nr, platz) -> {
            if (istEigenes(nr)) {
                felder.add(new Formularfeld(
                        nr,
                        platz.seite(),
                        platz.unterschrift() ? Feldart.UNTERSCHRIFT : Feldart.TEXT,
                        "",
                        null,
                        null,
                        List.of(),
                        false,
                        platz.lage()));
            }
        });
        Set<Integer> verschoben =
                plaetze.keySet().stream().filter(nr -> !istEigenes(nr)).collect(Collectors.toSet());
        return new Formular(
                formular.dokument(),
                formular.datei(),
                formular.zugeordnet(),
                new Formularinhalt(
                        inhalt.gesperrt(),
                        inhalt.unvollstaendig(),
                        inhalt.ohneFelder(),
                        inhalt.unsicher(),
                        List.copyOf(felder),
                        inhalt.text()),
                formular.angaben(),
                verschoben);
    }

    private Map<Integer, Platz> zu(UUID ich, Formular formular) {
        Map<Integer, Platz> plaetze = new TreeMap<>();
        jdbc.sql("""
                        select nr, seite, lage, unterschrift from formularstelle
                         where dokument_id = ? and person_id = ? and sha256 = ?
                        """).params(formular.dokument(), ich, summe(formular)).query(satz -> {
            plaetze.put(
                    satz.getInt("nr"),
                    new Platz(
                            satz.getInt("seite"),
                            List.of((Integer[]) satz.getArray("lage").getArray()),
                            satz.getBoolean("unterschrift")));
        });
        return plaetze;
    }

    /** @param formular aus {@link #setzeEin} */
    void setze(UUID ich, Formular formular, int nr, int seite, List<Integer> lage) {
        Formularfeld feld = formular.inhalt().felder().stream()
                .filter(eines -> eines.nr() == nr)
                .findFirst()
                .orElseThrow(NichtGefunden::new);
        pruefe(formular, seite, lage, istEigenes(nr) && feld.art() == Feldart.UNTERSCHRIFT);
        jdbc.sql("""
                        insert into formularstelle (dokument_id, person_id, sha256, nr, seite, lage)
                        values (?, ?, ?, ?, ?, ?)
                        on conflict (dokument_id, person_id, sha256, nr) do update
                          set seite = excluded.seite, lage = excluded.lage
                        """)
                .params(formular.dokument(), ich, summe(formular), nr, seite, lage.toArray(Integer[]::new))
                .update();
    }

    void entferne(UUID ich, Formular formular, int nr) {
        jdbc.sql("delete from formularstelle where dokument_id = ? and person_id = ? and sha256 = ? and nr = ?")
                .params(formular.dokument(), ich, summe(formular), nr)
                .update();
    }

    /**
     * @param unterschrift die eigene Unterschrift statt Text
     * @return die Nummer des neuen Felds
     */
    int ergaenze(UUID ich, Formular formular, int seite, List<Integer> lage, boolean unterschrift) {
        pruefe(formular, seite, lage, unterschrift);
        long eigene = formular.inhalt().felder().stream()
                .filter(feld -> istEigenes(feld.nr()))
                .count();
        if (eigene >= EIGENE_HOECHSTENS) {
            throw abgelehnt(Text.von("formular.fehler.zuVieleEigene", "hoechstens", EIGENE_HOECHSTENS));
        }
        return jdbc.sql("""
                        insert into formularstelle (dokument_id, person_id, sha256, nr, seite, lage, unterschrift)
                        select :dokument, :ich, :datei, greatest(max(nr), :gefundene) + 1, :seite, :lage,
                               :unterschrift
                          from formularstelle
                         where dokument_id = :dokument and person_id = :ich and sha256 = :datei
                        returning nr
                        """)
                .param("dokument", formular.dokument())
                .param("ich", ich)
                .param("datei", summe(formular))
                .param("gefundene", GEFUNDENE)
                .param("seite", seite)
                .param("lage", lage.toArray(Integer[]::new))
                .param("unterschrift", unterschrift)
                .query(Integer.class)
                .single();
    }

    private void pruefe(Formular formular, int seite, List<Integer> lage, boolean eigeneUnterschrift) {
        if (!formular.inhalt().ohneFelder() && !(eigeneUnterschrift && istPdf(formular))) {
            throw abgelehnt(Text.von("formular.fehler.nichtZuVerschieben"));
        }
        boolean passt = lage.size() == 4
                && lage.stream().allMatch(kante -> kante >= 0 && kante <= GANZ)
                && lage.get(2) - lage.get(0) >= BREITE_MINDESTENS
                && lage.get(3) - lage.get(1) >= HOEHE_MINDESTENS;
        boolean aufDerSeite = passt
                && jdbc.sql("select exists (select from seite where dokument_id = ? and nr = ?)")
                        .params(formular.dokument(), seite)
                        .query(Boolean.class)
                        .single();
        if (!aufDerSeite) {
            throw abgelehnt(Text.von("formular.fehler.stelle"));
        }
    }

    /** Word kennt keine Seiten, auf denen etwas einen festen Platz hätte. */
    private boolean istPdf(Formular formular) {
        return jdbc.sql("""
                        select exists (select from datei where dokument_id = ? and sha256 = ? and fassung_am is null
                                          and lower(mime) = 'application/pdf')
                        """)
                .params(formular.dokument(), summe(formular))
                .query(Boolean.class)
                .single();
    }

    private static byte[] summe(Formular formular) {
        return HexFormat.of().parseHex(formular.datei().sha256());
    }

    private static Abgelehnt abgelehnt(Text text) {
        return new Abgelehnt(HttpStatus.BAD_REQUEST, text);
    }
}
