package io.github.damaurer.wuehlmaus.texte;

import io.github.damaurer.wuehlmaus.texte.Erkennung.Wortlage;
import io.github.damaurer.wuehlmaus.texte.Lesung.Gewinnung;
import io.github.damaurer.wuehlmaus.texte.Lesung.Seite;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** Sammelt die Seiten eines Dokuments, räumt ihren Text auf und achtet auf die Grenzen. */
final class Textsammler {

    /** Mehrere tausend Seiten Fließtext. Mehr steht nur in Dateien, die es darauf anlegen. */
    static final int ZEICHEN_HOECHSTENS = 10_000_000;

    static final int SEITEN_HOECHSTENS = 5_000;

    /** Der Rest der Datei wird nicht mehr gelesen. */
    static final class GrenzeErreicht extends RuntimeException {

        GrenzeErreicht() {
            super(null, null, false, false);
        }
    }

    /** So weit hinter dem vorigen Wort wird das nächste noch gesucht. */
    private static final int SUCHWEITE = 200;

    /**
     * Ein Wort, wie es auf der Seite steht, noch nicht aufgeräumt.
     *
     * @param lage links, oben, rechts, unten in Zehntausendsteln der Seite
     */
    record Rohwort(String text, int[] lage) {}

    private static final Pattern TRENNSTELLE = Pattern.compile("\u00ad(\\h*\\R\\h*)?");
    private static final Pattern STEUERZEICHEN = Pattern.compile("[\\p{Cc}&&[^\\n\\t]]");
    private static final Pattern LEERZEICHEN = Pattern.compile("[\\h&&[^\\t]]");
    /** Beginnt nur am Anfang einer Folge, sonst dauert es bei Millionen Leerzeichen Stunden. */
    private static final Pattern ZEILENENDE = Pattern.compile("(?<!\\h)\\h++(?=\\n)");

    private static final Pattern LEERZEILEN = Pattern.compile("\\n{3,}");

    private final List<Seite> seiten = new ArrayList<>();
    private int zeichen;
    private boolean unvollstaendig;

    void nimm(String text, @Nullable Gewinnung gewinnung) {
        nimm(text, gewinnung, List.of());
    }

    /** @param woerter in der Reihenfolge des Textes */
    void nimm(String text, @Nullable Gewinnung gewinnung, List<Rohwort> woerter) {
        if (seiten.size() == SEITEN_HOECHSTENS) {
            unvollstaendig = true;
            throw new GrenzeErreicht();
        }
        String sauber = gewinnung == null ? "" : raeumeAuf(text);
        int frei = ZEICHEN_HOECHSTENS - zeichen;
        boolean zuLang = sauber.length() > frei;
        if (zuLang) {
            sauber = sauber.substring(0, frei);
        }
        zeichen += sauber.length();
        seiten.add(new Seite(sauber, gewinnung, lagen(sauber, woerter)));
        if (zuLang) {
            unvollstaendig = true;
            throw new GrenzeErreicht();
        }
    }

    void vermerkeUnvollstaendig() {
        unvollstaendig = true;
    }

    boolean unvollstaendig() {
        return unvollstaendig;
    }

    List<Seite> seiten() {
        return List.copyOf(seiten);
    }

    /** Findet die Wörter im aufgeräumten Text wieder. Eines, das dort anders aussieht, fehlt. */
    private static List<Wortlage> lagen(String text, List<Rohwort> woerter) {
        List<Wortlage> ergebnis = new ArrayList<>();
        int bisher = 0;
        for (Rohwort roh : woerter) {
            String wort = raeumeAuf(roh.text());
            int anfang = wort.isEmpty()
                    ? -1
                    : text.indexOf(wort, bisher, Math.min(text.length(), bisher + SUCHWEITE + wort.length()));
            if (anfang >= 0) {
                int[] lage = roh.lage();
                bisher = anfang + wort.length();
                ergebnis.add(new Wortlage(anfang, bisher, lage[0], lage[1], lage[2], lage[3], 100));
            }
        }
        return ergebnis;
    }

    /**
     * Umlaute aus zwei Zeichen werden eines, Trennstellen und besondere Leerzeichen verschwinden. Sonst
     * findet die Suche solche Wörter nicht.
     */
    static String raeumeAuf(String text) {
        String sauber = text.replace("\r\n", "\n")
                .replace('\r', '\n')
                .replace('\f', '\n')
                .replace('\u000b', '\n');
        sauber = TRENNSTELLE.matcher(sauber).replaceAll("");
        sauber = STEUERZEICHEN.matcher(sauber).replaceAll("");
        sauber = LEERZEICHEN.matcher(sauber).replaceAll(" ");
        sauber = ZEILENENDE.matcher(sauber).replaceAll("");
        sauber = LEERZEILEN.matcher(sauber).replaceAll("\n\n");
        return Normalizer.normalize(sauber, Normalizer.Form.NFC).strip();
    }
}
