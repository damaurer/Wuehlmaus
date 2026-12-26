package io.github.damaurer.wuehlmaus.texte;

import io.github.damaurer.wuehlmaus.texte.Bildvorbereitung.Lage;
import io.github.damaurer.wuehlmaus.texte.Bildvorbereitung.Punkt;
import io.github.damaurer.wuehlmaus.texte.Bildvorbereitung.Vorbereitet;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Feldart;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Formularfeld;
import io.github.damaurer.wuehlmaus.texte.Liniensuche.Fund;
import io.github.damaurer.wuehlmaus.texte.Liniensuche.Rechteck;
import io.github.damaurer.wuehlmaus.texte.Textsammler.Rohwort;
import io.github.damaurer.wuehlmaus.texte.Umfeld.Kasten;
import io.github.damaurer.wuehlmaus.texte.Umfeld.Teil;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * Findet die Felder einer Seite, die nur aus Linien, Kästchen und Schrift besteht. Schon Ausgefülltes ist kein Feld mehr.
 * Rechnet auf dem gerade gerichteten Bild, erst die Ergebnisse gelten wieder für die Seite, wie sie zu sehen ist.
 */
final class Feldsuche {

    /**
     * @param felder in der Reihenfolge, in der man sie liest
     * @param text mit einer Marke je Feld
     * @param schief so schräg, dass eingesetzter Text neben den Linien läge
     */
    record Ergebnis(List<Formularfeld> felder, String text, boolean schief) {}

    /**
     * @param beschriftung fehlt, wenn sie erst noch zu suchen ist
     * @param aufLinie es gibt keinen Rahmen, der sagt, wie hoch das Feld ist
     */
    private record Stelle(
            Rechteck lage,
            Feldart art,
            @Nullable Integer laenge,
            @Nullable String beschriftung,
            boolean mehrzeilig,
            boolean aufLinie) {

        /** Dort steht die Schrift, und dort steht auch die Beschriftung daneben. */
        Rechteck zeile(double schrift) {
            return aufLinie && !mehrzeilig
                    ? new Rechteck(
                            lage.links(),
                            Math.max(lage.oben(), (int) (lage.unten() - schrift)),
                            lage.rechts(),
                            lage.unten())
                    : lage;
        }
    }

    private static final int GANZ = 10_000;

    private static final int BLATTBREITE = 210;

    /** Alle folgenden Maße in Millimetern eines Blatts in A4. Niedriger schreibt niemand. */
    private static final double SCHRIFT = 3.2;

    private static final double ZEILE = 6;

    private static final double TEXT_MINDESTENS = 8;

    /** Neben einer Beschriftung oder über einer Linie */
    private static final double PLATZ_MINDESTENS = 12;

    /** Höhere Kästen sind keine Felder, sondern Rahmen. */
    private static final double FELD_HOECHSTENS = 70;

    private static final double MEHRZEILIG = 11;
    private static final double KLEIN = 8;
    private static final double RAND = 0.6;

    /** Kästchen für einzelne Zeichen stehen so dicht, Kästchen zum Ankreuzen nicht. */
    private static final double KAMM_LUECKE = 2.5;

    private static final double KAMM_UNGLEICH = 1;

    /** Ab so vielen Kästchen nebeneinander steht in jedem ein Zeichen. */
    private static final int KAMM = 4;

    /** Nur eine deutsche IBAN hat so viele Zeichen. */
    private static final int IBAN_LAENGE = 22;

    private static final double SCHIEF = 0.045;

    /** Weiter von der Kante aus zählt die Neigung nicht mehr, denn so lang sind die meisten Angaben. */
    private static final double ANGABE_BREITE = 40;

    private static final Pattern UNTERSCHRIFT = Pattern.compile("(?iu).*(unterschrift|signatur).*");

    private final Graubild bild;
    private final Lage lage;
    private final double mm;
    private final List<Teil> woerter;
    private final List<Rechteck> kaesten;
    private final Fund fund;

    /** Ohne solche, die nur die Querstriche von Buchstaben sind */
    private final List<Rechteck> linien;

    private Feldsuche(Vorbereitet blatt, List<Rohwort> rohe) {
        bild = blatt.bild();
        lage = blatt.lage();
        mm = Math.min(bild.breite(), bild.hoehe()) / (double) BLATTBREITE;
        // Striche und Punkte liest die Texterkennung oft als Zeichen.
        woerter = rohe.stream()
                .filter(wort -> wort.text().codePoints().anyMatch(Character::isLetterOrDigit))
                .map(this::geradegerueckt)
                .toList();
        kaesten = woerter.stream().map(wort -> pixel(wort.lage())).toList();
        fund = Liniensuche.suche(bild);
        linien = fund.linien().stream().filter(linie -> !istSchrift(linie)).toList();
    }

    /** Verlaufen die Querstriche kleiner Buchstaben ineinander, sehen sie aus wie eine Linie. Was dicht darunter steht, gehört nicht dazu. */
    private boolean istSchrift(Rechteck linie) {
        int y = mitteY(linie);
        int bedeckt = kaesten.stream()
                .filter(wort -> y > wort.oben() + wort.hoehe() / 5 && y < wort.unten() + RAND * mm)
                .mapToInt(wort ->
                        Math.max(0, Math.min(wort.rechts(), linie.rechts()) - Math.max(wort.links(), linie.links())))
                .sum();
        return bedeckt > linie.breite() / 2;
    }

    /**
     * @param bild so gedreht, dass die Schrift aufrecht steht
     * @param woerter mit ihrer Lage auf genau diesem Bild
     * @param ab Nummer des ersten Felds
     */
    static Ergebnis suche(Graubild bild, List<Rohwort> woerter, int seite, int ab) {
        return new Feldsuche(Bildvorbereitung.richteAus(Bildvorbereitung.gleicheLichtAus(bild), 0), woerter)
                .suche(seite, ab);
    }

    private Ergebnis suche(int seite, int ab) {
        List<Stelle> stellen = new ArrayList<>();
        nimmKleine(stellen);
        fund.zellen().stream().filter(zelle -> !istKlein(zelle)).forEach(zelle -> nimmZelle(zelle, stellen));
        linien.forEach(linie -> nimmLinie(linie, stellen));
        List<Stelle> geordnet =
                fasseZusammen(Umfeld.ordne(ohneUeberschneidung(stellen), stelle -> anteile(stelle.lage())));
        List<Kasten> darauf = geordnet.stream()
                .map(stelle -> new Kasten(anteile(stelle.lage()), stelle.art() == Feldart.ANKREUZEN))
                .toList();
        List<Formularfeld> felder = new ArrayList<>();
        List<Formularfeld> gerade = new ArrayList<>();
        for (Stelle stelle : geordnet) {
            String beschriftung = beschriftung(stelle, darauf);
            if (beschriftung.isEmpty() && stelle.aufLinie()) {
                continue; // Sie trennt nur Abschnitte oder ist die Kante des Blatts.
            }
            Feldart art =
                    stelle.art() == Feldart.TEXT && istUnterschrift(beschriftung) ? Feldart.UNTERSCHRIFT : stelle.art();
            int nr = ab + felder.size();
            gerade.add(feld(nr, seite, art, beschriftung, stelle, anteile(stelle.zeile(SCHRIFT * mm))));
            double breite = stelle.laenge() == null
                    ? Math.min(stelle.lage().breite(), ANGABE_BREITE * mm)
                    : stelle.lage().breite();
            felder.add(feld(nr, seite, art, beschriftung, stelle, wieZuSehen(stelle.lage(), breite)));
        }
        StringBuilder text = new StringBuilder();
        Umfeld.schreibe(woerter, gerade, text);
        boolean schief = Math.abs(lage.schraege()) + Math.abs(lage.faecher()) * bild.hoehe() / 2 > SCHIEF;
        return new Ergebnis(felder, text.toString(), schief);
    }

    static boolean istUnterschrift(String beschriftung) {
        return UNTERSCHRIFT.matcher(beschriftung).matches();
    }

    private String beschriftung(Stelle stelle, List<Kasten> darauf) {
        if (stelle.laenge() != null && stelle.laenge() == IBAN_LAENGE) {
            return "IBAN"; // Neben so vielen Strichen verliest sich die Texterkennung oft.
        }
        return stelle.beschriftung() != null
                ? stelle.beschriftung()
                : Umfeld.beschriftung(anteile(stelle.lage()), stelle.art() == Feldart.ANKREUZEN, woerter, darauf);
    }

    private static Formularfeld feld(int nr, int seite, Feldart art, String beschriftung, Stelle stelle, int[] lage) {
        return new Formularfeld(
                nr,
                seite,
                art,
                beschriftung,
                null,
                stelle.laenge(),
                List.of(),
                stelle.mehrzeilig(),
                Arrays.stream(lage).boxed().toList());
    }

    private boolean istKlein(Rechteck zelle) {
        return zelle.breite() <= KLEIN * mm && zelle.hoehe() <= 1.5 * KLEIN * mm;
    }

    /** Kästchen zum Ankreuzen, oder viele nebeneinander, je eines für ein Zeichen. */
    private void nimmKleine(List<Stelle> stellen) {
        List<Rechteck> kleine = new ArrayList<>(fund.kaestchen());
        fund.zellen().stream()
                .filter(this::istKlein)
                .filter(zelle -> Liniensuche.leer(bild, innen(zelle)))
                .forEach(kleine::add);
        kleine.sort(Comparator.comparingInt(Rechteck::links));
        List<List<Rechteck>> reihen = new ArrayList<>();
        for (Rechteck kasten : kleine) {
            reihen.stream()
                    .filter(reihe -> {
                        Rechteck letzter = reihe.getLast();
                        return kasten.links() - letzter.rechts() <= KAMM_LUECKE * mm
                                && Math.abs(mitteY(kasten) - mitteY(letzter)) <= kasten.hoehe() / 3
                                && kasten.links() > mitteX(letzter);
                    })
                    .findFirst()
                    .ifPresentOrElse(reihe -> reihe.add(kasten), () -> reihen.add(new ArrayList<>(List.of(kasten))));
        }
        for (List<Rechteck> reihe : reihen) {
            if (reihe.size() == 1) {
                Rechteck einzelnes = reihe.getFirst();
                if (einzelnes.breite() < 1.5 * einzelnes.hoehe() && einzelnes.hoehe() < 1.5 * einzelnes.breite()) {
                    stellen.add(new Stelle(einzelnes, Feldart.ANKREUZEN, null, null, false, false));
                }
                continue;
            }
            Rechteck ganz = new Rechteck(
                    reihe.getFirst().links(),
                    reihe.getFirst().oben(),
                    reihe.getLast().rechts(),
                    reihe.getFirst().unten());
            stellen.add(new Stelle(ganz, Feldart.TEXT, gleichmaessig(reihe) ? reihe.size() : null, null, false, false));
        }
    }

    private boolean gleichmaessig(List<Rechteck> reihe) {
        double kleinster = Double.MAX_VALUE;
        double groesster = 0;
        for (int i = 1; i < reihe.size(); i++) {
            double abstand = mitteX(reihe.get(i)) - mitteX(reihe.get(i - 1));
            kleinster = Math.min(kleinster, abstand);
            groesster = Math.max(groesster, abstand);
        }
        return reihe.size() >= KAMM && groesster - kleinster <= KAMM_UNGLEICH * mm;
    }

    private void nimmZelle(Rechteck zelle, List<Stelle> stellen) {
        if (zelle.breite() < TEXT_MINDESTENS * mm
                || zelle.hoehe() < SCHRIFT * mm
                || zelle.hoehe() > FELD_HOECHSTENS * mm
                || enthaeltWeiteres(zelle)) {
            return;
        }
        List<Integer> darin = woerterIn(zelle);
        Rechteck innen = innen(zelle);
        if (darin.isEmpty()) {
            nimm(innen, null, stellen);
            return;
        }
        int unten = darin.stream().mapToInt(i -> kaesten.get(i).unten()).max().orElseThrow();
        int rechts = darin.stream().mapToInt(i -> kaesten.get(i).rechts()).max().orElseThrow();
        String beschriftung = Umfeld.satz(darin.stream().map(woerter::get).toList());
        if (innen.unten() - unten >= SCHRIFT * mm) {
            nimm(new Rechteck(innen.links(), unten + 1, innen.rechts(), innen.unten()), beschriftung, stellen);
        } else if (innen.rechts() - rechts >= PLATZ_MINDESTENS * mm && !gehoertZurNaechsten(zelle)) {
            nimm(new Rechteck((int) (rechts + mm), innen.oben(), innen.rechts(), innen.unten()), beschriftung, stellen);
        }
    }

    private void nimm(Rechteck platz, @Nullable String beschriftung, List<Stelle> stellen) {
        if (Liniensuche.leer(bild, platz)) {
            stellen.add(new Stelle(platz, Feldart.TEXT, null, beschriftung, platz.hoehe() >= MEHRZEILIG * mm, false));
        }
    }

    private boolean enthaeltWeiteres(Rechteck zelle) {
        Rechteck innen = innen(zelle);
        return Stream.concat(linien.stream(), fund.kaestchen().stream()).anyMatch(innen::trifft);
    }

    /** In Tabellen steht die Beschriftung links vom Feld oder in der Zeile darüber. */
    private boolean gehoertZurNaechsten(Rechteck zelle) {
        Predicate<Rechteck> leer = andere -> woerterIn(andere).isEmpty() && Liniensuche.leer(bild, innen(andere));
        return fund.zellen().stream()
                .filter(andere -> andere != zelle)
                .filter(andere -> {
                    boolean rechts = Math.abs(andere.links() - zelle.rechts()) <= 2 * mm
                            && Math.abs(mitteY(andere) - mitteY(zelle)) <= zelle.hoehe() / 2;
                    boolean darunter = Math.abs(andere.oben() - zelle.unten()) <= 2 * mm
                            && Math.abs(andere.links() - zelle.links()) <= 2 * mm;
                    return rechts || darunter;
                })
                .anyMatch(leer);
    }

    /** Der breiteste freie Platz über einer Linie. */
    private void nimmLinie(Rechteck linie, List<Stelle> stellen) {
        int unten = linie.oben();
        Rechteck darueber = new Rechteck(linie.links(), (int) (unten - ZEILE * mm), linie.rechts(), (int) (unten + mm));
        int ab = linie.links();
        int links = ab;
        int rechts = ab;
        List<Rechteck> davor = kaesten.stream()
                .filter(wort ->
                        darueber.trifft(new Rechteck(wort.links(), mitteY(wort), wort.rechts(), mitteY(wort) + 1)))
                .filter(wort -> unten - wort.unten() < SCHRIFT * mm)
                .sorted(Comparator.comparingInt(Rechteck::links))
                .toList();
        for (Rechteck wort : davor) {
            if (wort.links() - ab > rechts - links) {
                links = ab;
                rechts = wort.links();
            }
            ab = Math.max(ab, (int) (wort.rechts() + mm));
        }
        if (linie.rechts() - ab > rechts - links) {
            links = ab;
            rechts = linie.rechts();
        }
        if (rechts - links < PLATZ_MINDESTENS * mm) {
            return;
        }
        int oben = (int) (unten - ZEILE * mm);
        for (Rechteck wort : kaesten) {
            if (wort.rechts() > links && wort.links() < rechts && mitteY(wort) < unten && wort.unten() > oben) {
                oben = wort.unten();
            }
        }
        if (unten - oben >= SCHRIFT * mm) {
            Rechteck platz = new Rechteck(links, Math.max(0, oben), rechts, unten);
            if (Liniensuche.leer(
                    bild, new Rechteck(links, (int) (unten - SCHRIFT * mm), rechts, (int) (unten - RAND * mm)))) {
                stellen.add(new Stelle(platz, Feldart.TEXT, null, null, false, true));
            }
        }
    }

    private List<Stelle> ohneUeberschneidung(List<Stelle> stellen) {
        List<Stelle> gute = new ArrayList<>();
        for (Stelle stelle : stellen) {
            if (gute.stream().noneMatch(andere -> andere.lage().trifft(innen(stelle.lage())))) {
                gute.add(stelle);
            }
        }
        return gute;
    }

    /** Gleich lange Linien untereinander, von denen nur die erste eine Beschriftung hat, sind Platz für einen Text. */
    private List<Stelle> fasseZusammen(List<Stelle> stellen) {
        List<Stelle> ergebnis = new ArrayList<>();
        List<Kasten> darauf = stellen.stream()
                .map(stelle -> new Kasten(anteile(stelle.lage()), stelle.art() == Feldart.ANKREUZEN))
                .toList();
        for (Stelle stelle : stellen) {
            Stelle vorige = ergebnis.isEmpty() ? null : ergebnis.getLast();
            if (vorige != null
                    && vorige.art() == Feldart.TEXT
                    && stelle.art() == Feldart.TEXT
                    && vorige.laenge() == null
                    && stelle.laenge() == null
                    && stelle.lage().links() <= vorige.lage().links() + mm
                    && Math.abs(stelle.lage().rechts() - vorige.lage().rechts()) <= 2 * mm
                    && stelle.lage().oben() - vorige.lage().unten() <= ZEILE * mm
                    && beschriftung(stelle, darauf).isEmpty()) {
                ergebnis.removeLast();
                Rechteck oben = vorige.lage();
                ergebnis.add(new Stelle(
                        new Rechteck(
                                oben.links(),
                                oben.oben(),
                                oben.rechts(),
                                stelle.lage().unten()),
                        Feldart.TEXT,
                        null,
                        beschriftung(vorige, darauf),
                        true,
                        true));
            } else {
                ergebnis.add(stelle);
            }
        }
        return ergebnis;
    }

    private List<Integer> woerterIn(Rechteck zelle) {
        List<Integer> darin = new ArrayList<>();
        for (int i = 0; i < kaesten.size(); i++) {
            int x = mitteX(kaesten.get(i));
            int y = mitteY(kaesten.get(i));
            if (x >= zelle.links() && x < zelle.rechts() && y >= zelle.oben() && y < zelle.unten()) {
                darin.add(i);
            }
        }
        return darin;
    }

    private Rechteck innen(Rechteck zelle) {
        int rand = (int) Math.round(RAND * mm);
        return new Rechteck(zelle.links() + rand, zelle.oben() + rand, zelle.rechts() - rand, zelle.unten() - rand);
    }

    private static int mitteX(Rechteck eines) {
        return (eines.links() + eines.rechts()) / 2;
    }

    private static int mitteY(Rechteck eines) {
        return (eines.oben() + eines.unten()) / 2;
    }

    private int[] anteile(Rechteck eines) {
        return new int[] {
            anteil(eines.links(), bild.breite()),
            anteil(eines.oben(), bild.hoehe()),
            anteil(eines.rechts(), bild.breite()),
            anteil(eines.unten(), bild.hoehe())
        };
    }

    private Rechteck pixel(int[] lage) {
        return new Rechteck(
                lage[0] * bild.breite() / GANZ,
                lage[1] * bild.hoehe() / GANZ,
                lage[2] * bild.breite() / GANZ,
                lage[3] * bild.hoehe() / GANZ);
    }

    private static int anteil(double stelle, int ganzes) {
        return (int) Math.clamp(Math.round(stelle * GANZ / ganzes), 0, GANZ);
    }

    /**
     * Auf dem ursprünglichen Bild. Liegt das Blatt dort schräg, stimmt es am Anfang des Felds am besten.
     *
     * @param breite so breit ist der Text wohl
     */
    private int[] wieZuSehen(Rechteck feld, double breite) {
        double x = feld.links() + breite / 2;
        Punkt von = lage.ursprung(x, mitteY(feld));
        int dx = (int) Math.round(von.x() - x);
        int dy = (int) Math.round(von.y() - mitteY(feld));
        return anteile(new Rechteck(feld.links() + dx, feld.oben() + dy, feld.rechts() + dx, feld.unten() + dy));
    }

    /** Wohin ein Wort beim Geraderichten kommt, die Umkehrung von {@link Lage#ursprung}. */
    private Teil geradegerueckt(Rohwort wort) {
        double x = (wort.lage()[0] + wort.lage()[2]) / 2.0 * bild.breite() / GANZ;
        double y = (wort.lage()[1] + wort.lage()[3]) / 2.0 * bild.hoehe() / GANZ;
        double u = x;
        double v = y;
        for (int i = 0; i < 8; i++) {
            Punkt von = lage.ursprung(u, v);
            u += x - von.x();
            v += y - von.y();
        }
        int dx = (int) Math.round((u - x) * GANZ / bild.breite());
        int dy = (int) Math.round((v - y) * GANZ / bild.hoehe());
        int[] alt = wort.lage();
        return new Teil(new int[] {alt[0] + dx, alt[1] + dy, alt[2] + dx, alt[3] + dy}, wort.text(), -1);
    }
}
