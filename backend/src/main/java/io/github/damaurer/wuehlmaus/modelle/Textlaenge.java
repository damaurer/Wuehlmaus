package io.github.damaurer.wuehlmaus.modelle;

import io.github.damaurer.wuehlmaus.api.Text;
import java.time.Duration;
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

    static Text text(Befund befund) {
        Text mehr = Text.von("llm.textlaenge.mehr", "token", EMPFOHLEN);
        if (befund.token() == 0) {
            return switch (befund.grenze()) {
                case ABGESCHNITTEN ->
                    Text.von("llm.textlaenge.kurzAbgeschnitten").dann(mehr);
                case ABGELEHNT -> Text.von("llm.textlaenge.kurzAbgelehnt").dann(mehr);
                case ABBRUCH -> Text.von("llm.textlaenge.kurzAbbruch");
                default -> Text.von("llm.textlaenge.kurzAnfangFehlt");
            };
        }
        boolean offen =
                befund.grenze() == Grenze.KEINE || befund.grenze() == Grenze.ZEIT || befund.grenze() == Grenze.ABBRUCH;
        int gerundet = befund.token() / 100 * 100;
        long seiten = Math.round(gerundet / 600.0);
        Text nutzbar = offen
                ? Text.von("llm.textlaenge.nutzbarMindestens", "token", gerundet, "seiten", seiten)
                : Text.von("llm.textlaenge.nutzbar", "token", gerundet, "seiten", seiten);
        Text text = switch (befund.grenze()) {
            case KEINE -> nutzbar;
            case ZEIT -> nutzbar.dann(Text.von("llm.textlaenge.zeit"));
            case ABBRUCH -> nutzbar.dann(Text.von("llm.textlaenge.abbruch"));
            case ABGESCHNITTEN -> nutzbar.dann(Text.von("llm.textlaenge.abgeschnitten"));
            case ABGELEHNT -> nutzbar.dann(Text.von("llm.textlaenge.abgelehnt"));
            case ANFANG_FEHLT -> nutzbar.dann(Text.von("llm.textlaenge.anfangFehlt"));
        };
        return offen || befund.token() >= EMPFOHLEN ? text : text.dann(mehr);
    }
}
