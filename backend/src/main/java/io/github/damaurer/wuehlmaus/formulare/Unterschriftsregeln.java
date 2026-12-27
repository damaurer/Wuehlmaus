package io.github.damaurer.wuehlmaus.formulare;

import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.formulare.Formulare.Formular;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Feldart;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Formularfeld;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Wo die App von selbst unterschreibt, und wann eine eingesetzte Unterschrift nicht genügt. */
@Component
class Unterschriftsregeln {

    /** Weiter hinten steht nichts mehr dazu. */
    private static final int SEITEN_HOECHSTENS = 20;

    /** Dort unterschreibt jemand anderes, oder es ist nicht klar, wer. */
    private static final Pattern ANDERE = Pattern.compile("(?iU)\\behe|partner|vertret|erziehung|\\beltern|betreue"
            + "|bevollmächtig|arbeitgeber|dienstherr|\\barzt|\\bärzt|praxis|zeug[ei]|vermiet|verkäuf|makler|berater"
            + "|bearbeit|behörde|\\bamt|bank\\b|kasse|schul|verein|mitarbeit|stempel|firma|\\bzweite|\\b2\\.");

    /** Jeder Teil hat eine feste Höchstlänge, sonst rechnet es bei langen Texten ewig. */
    private static final Pattern PAPIER = Pattern.compile("(?iU)\\bim original\\b"
            + "|\\boriginal-?(?:e |er |en )?unterschr|\\beigenhändig\\w{0,2} (?:zu )?unter(?:schr|zeich)"
            + "|\\bhandschriftlich\\w{0,2} (?:zu )?unter(?:schr|zeich)|\\bschriftform\\b"
            + "|\\b(?:nur|ausschließlich|zwingend) (?:per|mit der|auf dem) post"
            + "|\\b(?:nicht|keine?n?) [^.!?]{0,30}(?:per|als) (?:e-?mail|telefax|fax|kopie|scan)\\b");

    private static final Pattern VERNEINT =
            Pattern.compile("(?iU)\\b(?:nicht|nichts|kein\\w{0,2}|weder|ohne|statt)\\b[^.!?]{0,30}$");

    /** So weit davor kann eine Verneinung stehen. */
    private static final int DAVOR = 45;

    private final JdbcClient jdbc;

    Unterschriftsregeln(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Das Feld, in das die Unterschrift von selbst kommt. Lieber keines als ein falsches: Das Formular gehört nur dieser
     * Person, es gibt genau eine Stelle zum Unterschreiben, und dort ist niemand anderes genannt.
     *
     * @param dokument das die Person betrifft
     */
    static Optional<Integer> vonSelbst(Dokument dokument, Formular formular, boolean originalVerlangt) {
        List<Formularfeld> felder = formular.inhalt().felder().stream()
                .filter(feld -> feld.art() == Feldart.UNTERSCHRIFT && !Formularstellen.istEigenes(feld.nr()))
                .toList();
        return dokument.besitzer().size() == 1
                        && felder.size() == 1
                        && !formular.inhalt().unvollstaendig()
                        && !originalVerlangt
                        && felder.getFirst().lage() != null
                        && !ANDERE.matcher(felder.getFirst().beschriftung()).find()
                ? Optional.of(felder.getFirst().nr())
                : Optional.empty();
    }

    /** Ob das Formular wohl auf Papier mit echter Unterschrift zurückmuss. Läuft mit {@code Zugriff.alsPerson}. */
    boolean verlangtOriginal(Formular formular) {
        String text = jdbc.sql("""
                        select coalesce(string_agg(text, '. ' order by nr), '') from seite
                         where dokument_id = ? and nr <= ?
                        """)
                .params(formular.dokument(), SEITEN_HOECHSTENS)
                .query(String.class)
                .single();
        return verlangtOriginal(text) || verlangtOriginal(formular.inhalt().text());
    }

    static boolean verlangtOriginal(String text) {
        String zeile = text.replaceAll("\\s+", " ");
        Matcher stelle = PAPIER.matcher(zeile);
        while (stelle.find()) {
            String davor = zeile.substring(Math.max(0, stelle.start() - DAVOR), stelle.start());
            String danach = zeile.substring(stelle.end(), Math.min(zeile.length(), stelle.end() + DAVOR));
            if (!VERNEINT.matcher(davor).find() && !danach.matches("(?iU)\\w{0,10} (?:ist |sind |wird )?nicht\\b.*")) {
                return true;
            }
        }
        return false;
    }
}
