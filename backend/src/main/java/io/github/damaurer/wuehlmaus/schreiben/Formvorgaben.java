package io.github.damaurer.wuehlmaus.schreiben;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Schreibenart;
import io.github.damaurer.wuehlmaus.einordnung.KiAnweisungen;
import io.github.damaurer.wuehlmaus.schreiben.Briefherkunft.Briefstelle;
import java.text.BreakIterator;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Ob ein Dokument sagt, in welcher Form eine Kündigung oder Mitteilung ankommen muss. Die App gibt den Satz wieder, was er
 * rechtlich bedeutet, beurteilt sie nicht.
 */
@Component
class Formvorgaben {

    /** Die strengste zuerst. */
    enum Vorgabe {
        EINSCHREIBEN,
        /** Auf Papier mit eigener Unterschrift */
        SCHRIFTFORM,
        SCHRIFTLICH,
        /** Eine E-Mail genügt */
        TEXTFORM;

        /** Ob ein ausgedrucktes Bild der Unterschrift oder eine E-Mail wohl nicht genügt. */
        boolean verlangtPapier() {
            return this == EINSCHREIBEN || this == SCHRIFTFORM;
        }
    }

    /**
     * @param satz aus dem Dokument
     * @param text was das für dieses Schreiben heißt
     */
    record Formvorgabe(Vorgabe vorgabe, String satz, String titel, Briefstelle stelle, Text text) {}

    record Satz(Vorgabe vorgabe, String satz, int anfang, int ende) {}

    /** Weiter hinten steht nichts mehr dazu. */
    private static final int SEITEN_HOECHSTENS = 20;

    /** Längeres ist kein Satz, sondern eine Tabelle. */
    private static final int SATZ_HOECHSTENS = 500;

    private static final Pattern KUENDIGUNG = Pattern.compile("(?iU)kündig");
    private static final Pattern REKLAMATION =
            Pattern.compile("(?iU)reklam|beschwerde|beanstand|einwand|einwend|mängel|mangel");
    private static final Pattern AENDERUNG =
            Pattern.compile("(?iU)adress|anschrift|umzug|bankverbindung|kontoverbindung");

    /** Jeder Teil hat eine feste Höchstlänge, sonst rechnet es bei langen Texten ewig. */
    private static final Pattern NICHT_PER_EMAIL = Pattern.compile(
            "(?iU)\\b(?:nicht|keine?n?)\\b[^.!?,]{0,20}\\b(?:per|als|durch|via|mit)\\b[^.!?]{0,60}\\be-?mail"
                    + "|\\be-?mail\\b[^.!?,]{0,60}\\b(?:nicht|unwirksam|unzulässig|ausgeschlossen)\\b"
                    + "|\\btextform\\b[^.!?,]{0,40}\\bnicht\\b|\\b(?:nicht|keine)\\b[^.!?,]{0,20}\\btextform\\b");

    private static final Pattern TEXTFORM = Pattern.compile("(?iU)\\btextform\\b|\\be-?mail\\b");
    private static final Pattern EINSCHREIBEN = Pattern.compile("(?iU)\\beinschreiben\\b");
    private static final Pattern SCHRIFTFORM = Pattern.compile(
            "(?iU)\\bschriftform|\\beigenhändig|\\bhandschriftlich" + "|\\bim original\\b|\\boriginal-?unterschr");
    private static final Pattern SCHRIFTLICH = Pattern.compile("(?iU)\\bschriftlich");

    /** „Wir bestätigen die Kündigung schriftlich“ sagt nichts über das Schreiben selbst. */
    private static final Pattern VON_DORT = Pattern.compile("(?iU)\\b(?:wir|bestätig\\w{0,5})\\b");

    private static final Pattern VERNEINT = Pattern.compile(
            "(?iU)\\b(?:schriftform|einschreiben|schriftlich\\w{0,2})\\b[^.!?]{0,30}\\b(?:nicht (?:nötig|notwendig|erforderlich)|entbehrlich)\\b"
                    + "|\\b(?:kein|ohne)\\w{0,2} (?:schriftform|einschreiben)\\b");

    private final JdbcClient jdbc;

    Formvorgaben(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Läuft mit {@code Zugriff.alsPerson}.
     *
     * @param dokumente das erste, in dem etwas steht, zählt
     */
    Optional<Formvorgabe> zu(Schreibenart art, List<Dokument> dokumente) {
        return dokumente.stream()
                .map(dokument -> in(art, dokument))
                .filter(Objects::nonNull)
                .findFirst();
    }

    private @Nullable Formvorgabe in(Schreibenart art, Dokument dokument) {
        record Seitentext(int nr, String text) {}
        record Fund(int seite, Satz satz) {}
        return jdbc
                .sql("select nr, text from seite where dokument_id = ? and nr <= ? order by nr")
                .params(dokument.id(), SEITEN_HOECHSTENS)
                .query(Seitentext.class)
                .list()
                .stream()
                .flatMap(seite ->
                        in(art, KiAnweisungen.ueberdecke(seite.text()))
                                .map(satz -> new Fund(seite.nr(), satz))
                                .stream())
                .min(Comparator.comparing(fund -> fund.satz().vorgabe()))
                .map(fund -> new Formvorgabe(
                        fund.satz().vorgabe(),
                        fund.satz().satz(),
                        dokument.titel(),
                        new Briefstelle(
                                dokument.nummer(),
                                fund.seite(),
                                fund.satz().anfang(),
                                fund.satz().ende()),
                        text(fund.satz().vorgabe())))
                .orElse(null);
    }

    /** Der strengste Satz auf einer Seite. */
    static Optional<Satz> in(Schreibenart art, String seite) {
        Pattern worum = switch (art) {
            case KUENDIGUNG -> KUENDIGUNG;
            case REKLAMATION -> REKLAMATION;
            case AENDERUNG -> AENDERUNG;
        };
        BreakIterator saetze = BreakIterator.getSentenceInstance(Locale.GERMAN);
        // Zeilen brechen mitten im Satz um, Absätze nicht. Die Stellen bleiben dabei gleich.
        saetze.setText(seite.replaceAll("(?<!\n)\n(?!\n)", " ").replace("\n\n", ".\u2029"));
        Satz strengster = null;
        int anfang = saetze.first();
        for (int ende = saetze.next(); ende != BreakIterator.DONE; anfang = ende, ende = saetze.next()) {
            String roh = seite.substring(anfang, ende);
            String satz = roh.strip().replaceAll("\\s+", " ");
            if (satz.length() > SATZ_HOECHSTENS || !worum.matcher(satz).find()) {
                continue;
            }
            Vorgabe vorgabe = vorgabe(satz);
            if (vorgabe != null && (strengster == null || vorgabe.compareTo(strengster.vorgabe()) < 0)) {
                int ab = anfang + roh.length() - roh.stripLeading().length();
                strengster = new Satz(vorgabe, satz, ab, ab + roh.strip().length());
            }
        }
        return Optional.ofNullable(strengster);
    }

    private static @Nullable Vorgabe vorgabe(String satz) {
        boolean ohneEmail = NICHT_PER_EMAIL.matcher(satz).find();
        if (!ohneEmail && TEXTFORM.matcher(satz).find()) {
            return Vorgabe.TEXTFORM;
        }
        if (VON_DORT.matcher(satz).find() || VERNEINT.matcher(satz).find()) {
            return null;
        }
        if (EINSCHREIBEN.matcher(satz).find()) {
            return Vorgabe.EINSCHREIBEN;
        }
        return ohneEmail || SCHRIFTFORM.matcher(satz).find()
                ? Vorgabe.SCHRIFTFORM
                : SCHRIFTLICH.matcher(satz).find() ? Vorgabe.SCHRIFTLICH : null;
    }

    private static Text text(Vorgabe vorgabe) {
        return switch (vorgabe) {
            case EINSCHREIBEN -> Text.von("schreiben.form.einschreiben");
            case SCHRIFTFORM -> Text.von("schreiben.form.schriftform");
            case SCHRIFTLICH -> Text.von("schreiben.form.schriftlich");
            case TEXTFORM -> Text.von("schreiben.form.textform");
        };
    }
}
