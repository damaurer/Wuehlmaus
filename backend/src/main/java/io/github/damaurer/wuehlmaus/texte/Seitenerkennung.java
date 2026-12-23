package io.github.damaurer.wuehlmaus.texte;

import io.github.damaurer.wuehlmaus.texte.Bildvorbereitung.Lage;
import io.github.damaurer.wuehlmaus.texte.Bildvorbereitung.Punkt;
import io.github.damaurer.wuehlmaus.texte.Bildvorbereitung.Vorbereitet;
import io.github.damaurer.wuehlmaus.texte.Erkennung.Wortlage;
import io.github.damaurer.wuehlmaus.texte.Texterkennung.Wort;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Bereitet das Bild einer Seite vor, lässt es lesen und macht aus den Wörtern einen Text. */
final class Seitenerkennung {

    /** Darunter liegt die Seite vielleicht anders herum als gedacht. */
    private static final int GUETE_FRAGLICH = 60;

    /** Darunter ist es kein Text, sondern zum Beispiel das Foto einer Landschaft oder Handschrift. */
    private static final int GUETE_KEIN_TEXT = 30;

    /** Einzelne Satzzeichen sind darunter meistens Flecken. */
    private static final int ZEICHEN_SICHER = 60;

    /** Weniger Flecken in der Größe von Buchstaben sind auch auf einer leeren Seite. */
    private static final int GENUG_BUCHSTABEN = 10;

    private static final int GANZ = 10_000;

    private record Versuch(List<Wort> woerter, Lage lage, int viertel, int guete) {}

    private final Texterkennung texterkennung;

    Seitenerkennung(Texterkennung texterkennung) {
        this.texterkennung = texterkennung;
    }

    /** @param bild so, wie die Seite angezeigt wird */
    Erkennung erkenne(Graubild bild) throws IOException {
        Schriftbild schrift = Schriftbild.aus(Bildvorbereitung.gleicheLichtAus(bild));
        int vermutet = texterkennung.vierteldrehungen(schrift.bild());
        Versuch bester = versuche(schrift, vermutet);
        if (bester.guete() < GUETE_FRAGLICH && schrift.buchstaben() >= GENUG_BUCHSTABEN) {
            for (int weitere = 1; weitere < 4; weitere++) {
                Versuch anderer = versuche(schrift, (vermutet + weitere) % 4);
                if (anderer.guete() > bester.guete()) {
                    bester = anderer;
                }
            }
        }
        if (bester.guete() < GUETE_KEIN_TEXT) {
            return schrift.buchstaben() < GENUG_BUCHSTABEN ? Erkennung.LEER : Erkennung.UNLESBAR;
        }
        return fasseZusammen(bester);
    }

    private Versuch versuche(Schriftbild schrift, int viertel) throws IOException {
        Vorbereitet vorbereitet =
                Bildvorbereitung.richteAus(schrift.bild().gedreht(viertel), schrift.buchstabenhoehe());
        List<Wort> woerter = texterkennung.erkenne(vorbereitet.bild()).stream()
                .filter(wort -> wort.sicherheit() >= ZEICHEN_SICHER
                        || wort.text().codePoints().anyMatch(Character::isLetterOrDigit))
                .toList();
        return new Versuch(woerter, vorbereitet.lage(), viertel, guete(woerter));
    }

    /** Die mittlere Sicherheit, in der lange Wörter mehr zählen als kurze. */
    private static int guete(List<Wort> woerter) {
        long summe = 0;
        long zeichen = 0;
        for (Wort wort : woerter) {
            summe += (long) wort.sicherheit() * wort.text().length();
            zeichen += wort.text().length();
        }
        return zeichen == 0 ? 0 : (int) (summe / zeichen);
    }

    private static Erkennung fasseZusammen(Versuch versuch) {
        StringBuilder text = new StringBuilder();
        List<Wortlage> lagen = new ArrayList<>();
        Wort voriges = null;
        for (Wort wort : versuch.woerter()) {
            String sauber = Textsammler.raeumeAuf(wort.text());
            if (sauber.isEmpty()) {
                continue;
            }
            if (voriges != null) {
                text.append(voriges.absatz() != wort.absatz() ? "\n\n" : voriges.zeile() != wort.zeile() ? "\n" : " ");
            }
            int anfang = text.length();
            text.append(sauber);
            lagen.add(lage(wort, versuch.lage(), anfang, text.length()));
            voriges = wort;
        }
        return new Erkennung(text.toString(), versuch.guete(), versuch.viertel() * 90, lagen);
    }

    /** Das Rechteck auf der Seite, in das das Wort auch dann passt, wenn die Zeile schräg liegt. */
    private static Wortlage lage(Wort wort, Lage lage, int anfang, int ende) {
        List<Punkt> ecken = List.of(
                lage.ursprung(wort.links(), wort.oben()),
                lage.ursprung(wort.rechts(), wort.oben()),
                lage.ursprung(wort.links(), wort.unten()),
                lage.ursprung(wort.rechts(), wort.unten()));
        return new Wortlage(
                anfang,
                ende,
                anteil(ecken.stream().mapToDouble(Punkt::x).min().orElseThrow(), lage.breite()),
                anteil(ecken.stream().mapToDouble(Punkt::y).min().orElseThrow(), lage.hoehe()),
                anteil(ecken.stream().mapToDouble(Punkt::x).max().orElseThrow(), lage.breite()),
                anteil(ecken.stream().mapToDouble(Punkt::y).max().orElseThrow(), lage.hoehe()),
                wort.sicherheit());
    }

    private static int anteil(double stelle, int ganzes) {
        return (int) Math.clamp(Math.round(stelle * GANZ / ganzes), 0, GANZ);
    }
}
