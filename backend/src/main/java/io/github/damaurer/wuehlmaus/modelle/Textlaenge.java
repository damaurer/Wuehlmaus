package io.github.damaurer.wuehlmaus.modelle;

import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;

/**
 * Misst, wie lang ein Text sein darf, den das LLM wirklich ganz liest.
 *
 * <p>Ganz vorn im Text steht ein Kennwort, nach dem am Ende gefragt wird. Schneidet der Server etwas
 * ab, zählt er weniger Token als erwartet, oder das Kennwort ist weg.
 */
final class Textlaenge {

    /** So viel braucht es, um mehrere Textstellen oder einen langen Brief auf einmal zu lesen. */
    static final int EMPFOHLEN = 8000;

    private static final int[] STUFEN = {EMPFOHLEN, 16000, 32000};
    private static final int EINGRENZEN = 3;
    private static final int SAETZE_ZUM_EICHEN = 80;
    /** Ungefähr so viel zählen die Frage und das, was der Server selbst um sie herum schreibt. */
    private static final int TOKEN_UM_DEN_TEXT = 40;

    private static final String SATZ = "Der Garten hinter dem Haus ist im Sommer besonders grün. ";

    /** @param token wie viele Token der Server gelesen haben will, 0 ohne Angabe */
    record Antwort(String text, int token) {}

    enum Grenze {
        KEINE,
        ABGESCHNITTEN,
        ABGELEHNT,
        /** Das Modell findet nicht, was am Anfang stand. */
        ANFANG_FEHLT,
        /** Auf diesem Gerät dauert mehr zu lange. */
        ZEIT,
        ABBRUCH
    }

    /** @param token die längste geprüfte Länge, mit der es noch ging */
    record Befund(int token, Grenze grenze) {}

    private record Messung(boolean anfangGefunden, int token) {}

    private final Function<String, Antwort> llm;
    private final long ende;

    private boolean findetKennwort;
    private double tokenJeSatz;
    private double nanosJeToken;

    /** @param geduld so lange darf das Messen ungefähr dauern */
    Textlaenge(Function<String, Antwort> llm, Duration geduld) {
        this.llm = llm;
        this.ende = System.nanoTime() + geduld.toNanos();
    }

    Befund miss() {
        Grenze grenze;
        try {
            grenze = eiche();
        } catch (RuntimeException e) {
            grenze = grenzeAus(e);
        }
        if (grenze != Grenze.KEINE) {
            return new Befund(0, grenze);
        }
        int gut = (int) (tokenJeSatz * SAETZE_ZUM_EICHEN);
        int schlecht = 0;
        for (int stufe : STUFEN) {
            grenze = pruefe(stufe);
            if (grenze == Grenze.ANFANG_FEHLT) {
                // Kleine Modelle verlesen sich auch einmal.
                grenze = pruefe(stufe);
            }
            if (grenze != Grenze.KEINE) {
                schlecht = stufe;
                break;
            }
            gut = stufe;
        }
        if (grenze == Grenze.KEINE || grenze == Grenze.ZEIT || grenze == Grenze.ABBRUCH) {
            return new Befund(gut, grenze);
        }
        if (grenze != Grenze.ANFANG_FEHLT) {
            // Der Server zählt oder meldet verlässlich. Dann verfälscht ein unaufmerksames Modell nur das Ergebnis.
            findetKennwort = false;
        }
        for (int i = 0; i < EINGRENZEN; i++) {
            int mitte = (gut + schlecht) / 2;
            Grenze hier = pruefe(mitte);
            if (hier == Grenze.KEINE) {
                gut = mitte;
            } else {
                schlecht = mitte;
            }
        }
        return new Befund(gut, grenze);
    }

    /** Ein kurzer Text zeigt, wie der Server zählt, wie schnell er ist und ob das Modell mitspielt. */
    private Grenze eiche() {
        long beginn = System.nanoTime();
        Messung messung = frage(SAETZE_ZUM_EICHEN);
        long dauer = System.nanoTime() - beginn;
        int zeichen = SATZ.length() * SAETZE_ZUM_EICHEN;
        findetKennwort = messung.anfangGefunden();
        if (messung.token() == 0 && !findetKennwort) {
            return Grenze.ANFANG_FEHLT;
        }
        // Kein Modell packt acht Zeichen dieses Texts in ein Token.
        if (messung.token() > 0 && messung.token() < zeichen / 8) {
            return Grenze.ABGESCHNITTEN;
        }
        double token = messung.token() > 0 ? messung.token() : zeichen / 4.5;
        tokenJeSatz = (token - TOKEN_UM_DEN_TEXT) / SAETZE_ZUM_EICHEN;
        nanosJeToken = dauer / token;
        return Grenze.KEINE;
    }

    private Grenze pruefe(int laenge) {
        long beginn = System.nanoTime();
        // Die empfohlene Länge zählt immer. Schneidet ein Server ab, antwortet er darauf sogar schnell.
        if (laenge > EMPFOHLEN && beginn + nanosJeToken * laenge > ende) {
            return Grenze.ZEIT;
        }
        try {
            Messung messung = frage((int) (laenge / tokenJeSatz));
            nanosJeToken = (double) (System.nanoTime() - beginn) / laenge;
            if (messung.token() > 0 && messung.token() < 0.96 * laenge) {
                return Grenze.ABGESCHNITTEN;
            }
            return findetKennwort && !messung.anfangGefunden() ? Grenze.ANFANG_FEHLT : Grenze.KEINE;
        } catch (RuntimeException e) {
            return grenzeAus(e);
        }
    }

    private static Grenze grenzeAus(RuntimeException fehler) {
        return Stoerung.status(fehler).isPresent() ? Grenze.ABGELEHNT : Grenze.ABBRUCH;
    }

    /** Jedes Mal ein neues Kennwort, sonst nähme der Server den Anfang aus seinem Zwischenspeicher. */
    private Messung frage(int saetze) {
        String kennwort = Integer.toString(ThreadLocalRandom.current().nextInt(10_000, 100_000));
        Antwort antwort = llm.apply("Das Kennwort lautet " + kennwort + ".\n" + SATZ.repeat(saetze)
                + "\nWie lautet das Kennwort vom Anfang? Antworte nur mit der Zahl.");
        return new Messung(antwort.text().contains(kennwort), antwort.token());
    }

    static String text(Befund befund) {
        String mehr = String.format(
                Locale.GERMANY, " Stelle dort eine Kontextlänge von mindestens %,d Token ein.", EMPFOHLEN);
        if (befund.token() == 0) {
            return switch (befund.grenze()) {
                case ABGESCHNITTEN ->
                    "Der Server schneidet schon einen Text von zwei Seiten ab, ohne es zu melden." + mehr;
                case ABGELEHNT -> "Der Server lehnt schon einen Text von zwei Seiten ab." + mehr;
                case ABBRUCH -> "Bei einem Text von zwei Seiten brach die Verbindung ab oder die Antwort kam zu spät.";
                default ->
                    "Das Modell findet eine Angabe am Anfang eines Texts von zwei Seiten nicht wieder. Versuche es mit"
                            + " einem anderen Modell oder einer größeren Kontextlänge.";
            };
        }
        boolean offen =
                befund.grenze() == Grenze.KEINE || befund.grenze() == Grenze.ZEIT || befund.grenze() == Grenze.ABBRUCH;
        int gerundet = befund.token() / 100 * 100;
        String nutzbar = String.format(
                Locale.GERMANY,
                "Nutzbar sind %srund %,d Token, das sind etwa %d Seiten Text.",
                offen ? "mindestens " : "",
                gerundet,
                Math.round(gerundet / 600.0));
        String warum = switch (befund.grenze()) {
            case KEINE -> "";
            case ZEIT -> " Mehr dauert auf diesem Gerät zu lange für den Test.";
            case ABBRUCH -> " Bei längeren Texten brach die Verbindung ab, oder die Antwort kam zu spät.";
            case ABGESCHNITTEN -> " Längere Texte schneidet der Server ab, ohne es zu melden.";
            case ABGELEHNT -> " Längere Texte lehnt der Server ab.";
            case ANFANG_FEHLT -> " Bei längeren Texten geht der Anfang verloren.";
        };
        return nutzbar + warum + (offen || befund.token() >= EMPFOHLEN ? "" : mehr);
    }
}
