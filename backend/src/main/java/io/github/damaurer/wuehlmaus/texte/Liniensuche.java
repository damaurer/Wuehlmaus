package io.github.damaurer.wuehlmaus.texte;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * Findet auf dem Bild einer Seite, wo jemand etwas eintragen soll: Linien, umrandete Felder und Kästchen. Was daneben
 * steht, kennt sie nicht. Alle Maße in Pixeln.
 */
final class Liniensuche {

    /** @param links die Kanten, alle einschließlich der linken und oberen, ausschließlich der übrigen */
    record Rechteck(int links, int oben, int rechts, int unten) {

        int breite() {
            return rechts - links;
        }

        int hoehe() {
            return unten - oben;
        }

        boolean trifft(Rechteck anderes) {
            return links < anderes.rechts && rechts > anderes.links && oben < anderes.unten && unten > anderes.oben;
        }
    }

    /**
     * @param linien waagerechte, die keine Zelle begrenzen
     * @param zellen rundherum umrandet
     * @param kaestchen kleine Quadrate zum Ankreuzen, nur die leeren
     */
    record Fund(List<Rechteck> linien, List<Rechteck> zellen, List<Rechteck> kaestchen) {}

    private static final int BLATTBREITE = 210;

    /** Dunkler als das Papier, auch bei dünnen, blassen Linien. */
    private static final int DUNKEL = 205;

    /** Alle folgenden Maße in Millimetern eines Blatts in A4. Aus so langen Stücken setzt sich eine Linie zusammen. */
    private static final double STUECK = 3;

    /** So viel darf in einer Linie fehlen. */
    private static final double LUECKE = 0.4;

    private static final double LINIE_MINDESTENS = 5;
    private static final double LINIE_DICKE = 1.2;

    /** Auf Fotos sind Linien ein wenig schräg. */
    private static final double LINIE_NEIGUNG = 0.03;

    private static final double PUNKT_HOECHSTENS = 1.5;
    private static final double PUNKTE_ABSTAND = 1.8;
    private static final int PUNKTE_MINDESTENS = 12;
    private static final double PUNKTREIHE_MINDESTENS = 12;

    /** Anteil des üblichen Abstands */
    private static final double PUNKTE_UNGLEICH = 0.3;

    /** So viele Abstände müssen gleich sein, denn Staub kommt überall dazwischen. */
    private static final double PUNKTE_GLEICHE = 0.7;

    /** Feiner braucht die Suche nach Zellen nicht zu sein. */
    private static final double RASTER = 0.25;

    /** So weit dürfen die Linien einer Zelle auseinanderklaffen. */
    private static final double ECKE = 0.8;

    private static final double ZELLE_MINDESTENS = 2.5;
    private static final double ZELLE_FUELLUNG = 0.85;

    private static final double KAESTCHEN_MINDESTENS = 2.2;
    private static final double KAESTCHEN_HOECHSTENS = 6.5;

    /** So viel jeder Kante muss zu sehen sein, sonst ist es ein Buchstabe. */
    private static final double KAESTCHEN_KANTE = 0.85;

    private static final double KAESTCHEN_LEER = 0.04;

    private static final double STAUB = 0.012;

    private final Graubild bild;
    private final double mm;
    private final boolean[] dunkel;

    private Liniensuche(Graubild bild) {
        this.bild = bild;
        mm = Math.min(bild.breite(), bild.hoehe()) / (double) BLATTBREITE;
        dunkel = new boolean[bild.punkte().length];
        for (int i = 0; i < dunkel.length; i++) {
            dunkel[i] = (bild.punkte()[i] & 255) < DUNKEL;
        }
    }

    /** @param bild mit waagerechten Zeilen und überall weißem Papier, siehe {@link Bildvorbereitung} */
    static Fund suche(Graubild bild) {
        return new Liniensuche(bild).suche();
    }

    private Fund suche() {
        List<Rechteck> waagerechte = striche(dunkel, bild.breite(), bild.hoehe());
        List<Rechteck> senkrechte =
                striche(gekippt(dunkel, bild.breite(), bild.hoehe()), bild.hoehe(), bild.breite()).stream()
                        .map(strich -> new Rechteck(strich.oben(), strich.links(), strich.unten(), strich.rechts()))
                        .toList();
        List<Rechteck> flecken = flecken(dunkel, bild.breite(), bild.hoehe());
        List<Rechteck> kaestchen = flecken.stream().filter(this::istKaestchen).toList();
        List<Rechteck> zellen = zellen(waagerechte, senkrechte).stream()
                .filter(zelle -> kaestchen.stream().noneMatch(zelle::trifft))
                .toList();
        List<Rechteck> linien = new ArrayList<>(waagerechte);
        linien.addAll(punktreihen(flecken));
        linien.removeIf(linie -> zellen.stream().anyMatch(zelle -> begrenzt(linie, zelle)));
        return new Fund(linien, zellen, kaestchen);
    }

    /** Ob in einem Bereich nichts steht als Staub. */
    static boolean leer(Graubild bild, Rechteck bereich) {
        int anzahl = 0;
        for (int y = Math.max(0, bereich.oben()); y < Math.min(bild.hoehe(), bereich.unten()); y++) {
            for (int x = Math.max(0, bereich.links()); x < Math.min(bild.breite(), bereich.rechts()); x++) {
                anzahl += bild.wert(x, y) < DUNKEL ? 1 : 0;
            }
        }
        return anzahl <= bereich.breite() * (long) bereich.hoehe() * STAUB;
    }

    /** Waagerechte Striche, auch solche mit kleinen Lücken. */
    private List<Rechteck> striche(boolean[] punkte, int breite, int hoehe) {
        int stueck = (int) (STUECK * mm);
        int luecke = Math.max(1, (int) (LUECKE * mm));
        boolean[] lange = new boolean[punkte.length];
        for (int y = 0; y < hoehe; y++) {
            int anfang = -1;
            int ende = -1;
            for (int x = 0; x <= breite; x++) {
                boolean an = x < breite && punkte[y * breite + x];
                if (an) {
                    anfang = anfang < 0 ? x : anfang;
                    ende = x + 1;
                } else if (anfang >= 0 && (x == breite || x - ende >= luecke)) {
                    if (ende - anfang >= stueck) {
                        Arrays.fill(lange, y * breite + anfang, y * breite + ende, true);
                    }
                    anfang = -1;
                }
            }
        }
        return verbunden(flecken(lange, breite, hoehe).stream()
                .filter(fleck -> fleck.hoehe() <= LINIE_DICKE * mm + LINIE_NEIGUNG * fleck.breite())
                .toList());
    }

    /** Stücke derselben Linie, zwischen denen etwas fehlt oder darüber geschrieben ist. */
    private List<Rechteck> verbunden(List<Rechteck> stuecke) {
        List<Rechteck> linien = new ArrayList<>();
        for (Rechteck stueck : stuecke.stream()
                .sorted(Comparator.comparingInt(Rechteck::links))
                .toList()) {
            int passende = -1;
            for (int i = 0; i < linien.size() && passende < 0; i++) {
                Rechteck linie = linien.get(i);
                if (stueck.links() - linie.rechts() <= ECKE * mm
                        && stueck.oben() <= linie.unten() + LUECKE * mm
                        && stueck.unten() >= linie.oben() - LUECKE * mm) {
                    passende = i;
                }
            }
            if (passende < 0) {
                linien.add(stueck);
            } else {
                linien.set(passende, umfasst(linien.get(passende), stueck));
            }
        }
        linien.removeIf(linie -> linie.breite() < LINIE_MINDESTENS * mm);
        return linien;
    }

    private static Rechteck umfasst(Rechteck a, Rechteck b) {
        return new Rechteck(
                Math.min(a.links(), b.links()),
                Math.min(a.oben(), b.oben()),
                Math.max(a.rechts(), b.rechts()),
                Math.max(a.unten(), b.unten()));
    }

    /** Linien aus Punkten oder kurzen Strichen. */
    private List<Rechteck> punktreihen(List<Rechteck> flecken) {
        List<Rechteck> reihen = new ArrayList<>();
        List<List<Integer>> anfaenge = new ArrayList<>();
        for (Rechteck punkt : flecken.stream()
                .filter(fleck -> fleck.breite() <= PUNKT_HOECHSTENS * mm && fleck.hoehe() <= PUNKT_HOECHSTENS / 2 * mm)
                .sorted(Comparator.comparingInt(Rechteck::links))
                .toList()) {
            int passende = -1;
            for (int i = reihen.size() - 1; i >= 0 && passende < 0; i--) {
                Rechteck reihe = reihen.get(i);
                if (punkt.links() - reihe.rechts() <= PUNKTE_ABSTAND * mm
                        && punkt.links() >= reihe.links()
                        && Math.abs(punkt.unten() - reihe.unten()) <= LUECKE * mm) {
                    passende = i;
                }
            }
            if (passende < 0) {
                reihen.add(punkt);
                anfaenge.add(new ArrayList<>(List.of(punkt.links())));
            } else {
                // Die Unterkante folgt der Reihe, falls sie schräg liegt.
                Rechteck reihe = reihen.get(passende);
                reihen.set(passende, new Rechteck(reihe.links(), punkt.oben(), punkt.rechts(), punkt.unten()));
                anfaenge.get(passende).add(punkt.links());
            }
        }
        List<Rechteck> lange = new ArrayList<>();
        for (int i = 0; i < reihen.size(); i++) {
            if (reihen.get(i).breite() >= PUNKTREIHE_MINDESTENS * mm && gleichmaessig(anfaenge.get(i))) {
                lange.add(reihen.get(i));
            }
        }
        return lange;
    }

    /** Punkte einer Linie haben alle denselben Abstand, die von Buchstaben und Staub nicht. */
    private static boolean gleichmaessig(List<Integer> anfaenge) {
        if (anfaenge.size() < PUNKTE_MINDESTENS) {
            return false;
        }
        int[] abstaende = new int[anfaenge.size() - 1];
        for (int i = 0; i < abstaende.length; i++) {
            abstaende[i] = anfaenge.get(i + 1) - anfaenge.get(i);
        }
        Arrays.sort(abstaende);
        double mittlerer = abstaende[abstaende.length / 2];
        long gleiche = Arrays.stream(abstaende)
                .filter(abstand -> Math.abs(abstand - mittlerer) <= Math.max(2, PUNKTE_UNGLEICH * mittlerer))
                .count();
        return gleiche >= PUNKTE_GLEICHE * abstaende.length;
    }

    /** Zeichnet die Linien dick in ein grobes Bild. Zellen sind die Flächen, die sie einschließen. */
    private List<Rechteck> zellen(List<Rechteck> waagerechte, List<Rechteck> senkrechte) {
        double feld = RASTER * mm;
        int breite = (int) (bild.breite() / feld) + 1;
        int hoehe = (int) (bild.hoehe() / feld) + 1;
        boolean[] frei = new boolean[breite * hoehe];
        Arrays.fill(frei, true);
        int ueber = (int) Math.round(ECKE / RASTER);
        for (Rechteck linie : waagerechte) {
            zeichne(frei, breite, hoehe, linie, feld, ueber, 0);
        }
        for (Rechteck linie : senkrechte) {
            zeichne(frei, breite, hoehe, linie, feld, 0, ueber);
        }
        double mindestens = ZELLE_MINDESTENS / RASTER;
        return gebiete(frei, breite, hoehe).stream()
                .filter(gebiet -> gebiet.kasten().links() > 0
                        && gebiet.kasten().oben() > 0
                        && gebiet.kasten().rechts() < breite
                        && gebiet.kasten().unten() < hoehe)
                .filter(gebiet -> gebiet.kasten().breite() >= mindestens
                        && gebiet.kasten().hoehe() >= mindestens
                        && gebiet.punkte()
                                >= ZELLE_FUELLUNG
                                        * gebiet.kasten().breite()
                                        * gebiet.kasten().hoehe())
                .map(gebiet -> new Rechteck(
                        (int) (gebiet.kasten().links() * feld),
                        (int) (gebiet.kasten().oben() * feld),
                        (int) (gebiet.kasten().rechts() * feld),
                        (int) (gebiet.kasten().unten() * feld)))
                .toList();
    }

    private static void zeichne(
            boolean[] frei, int breite, int hoehe, Rechteck linie, double feld, int ueberX, int ueberY) {
        for (int y = Math.max(0, (int) (linie.oben() / feld) - ueberY);
                y <= Math.min(hoehe - 1, (int) ((linie.unten() - 1) / feld) + ueberY);
                y++) {
            for (int x = Math.max(0, (int) (linie.links() / feld) - ueberX);
                    x <= Math.min(breite - 1, (int) ((linie.rechts() - 1) / feld) + ueberX);
                    x++) {
                frei[y * breite + x] = false;
            }
        }
    }

    /** Ob die Linie der obere oder untere Rand der Zelle ist. */
    private boolean begrenzt(Rechteck linie, Rechteck zelle) {
        double nahe = 2 * ECKE * mm;
        boolean anDerKante =
                Math.abs(linie.oben() - zelle.unten()) <= nahe || Math.abs(linie.unten() - zelle.oben()) <= nahe;
        int gemeinsam = Math.min(linie.rechts(), zelle.rechts()) - Math.max(linie.links(), zelle.links());
        return anDerKante && gemeinsam >= zelle.breite() / 2;
    }

    private boolean istKaestchen(Rechteck fleck) {
        int kleine = Math.min(fleck.breite(), fleck.hoehe());
        int grosse = Math.max(fleck.breite(), fleck.hoehe());
        if (kleine < KAESTCHEN_MINDESTENS * mm || grosse > KAESTCHEN_HOECHSTENS * mm || grosse > 1.3 * kleine) {
            return false;
        }
        int rand = Math.max(2, (int) Math.round(kleine * 0.2));
        double oben = 0;
        double unten = 0;
        for (int x = fleck.links(); x < fleck.rechts(); x++) {
            oben += dunkelIn(x, fleck.oben(), x + 1, fleck.oben() + rand) ? 1 : 0;
            unten += dunkelIn(x, fleck.unten() - rand, x + 1, fleck.unten()) ? 1 : 0;
        }
        double links = 0;
        double rechts = 0;
        for (int y = fleck.oben(); y < fleck.unten(); y++) {
            links += dunkelIn(fleck.links(), y, fleck.links() + rand, y + 1) ? 1 : 0;
            rechts += dunkelIn(fleck.rechts() - rand, y, fleck.rechts(), y + 1) ? 1 : 0;
        }
        if (Math.min(oben, unten) < KAESTCHEN_KANTE * fleck.breite()
                || Math.min(links, rechts) < KAESTCHEN_KANTE * fleck.hoehe()) {
            return false;
        }
        int innen = 0;
        int flaeche = 0;
        for (int y = fleck.oben() + rand; y < fleck.unten() - rand; y++) {
            for (int x = fleck.links() + rand; x < fleck.rechts() - rand; x++) {
                innen += dunkel[y * bild.breite() + x] ? 1 : 0;
                flaeche++;
            }
        }
        return innen <= KAESTCHEN_LEER * flaeche;
    }

    private boolean dunkelIn(int links, int oben, int rechts, int unten) {
        for (int y = oben; y < unten; y++) {
            for (int x = links; x < rechts; x++) {
                if (dunkel[y * bild.breite() + x]) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean[] gekippt(boolean[] punkte, int breite, int hoehe) {
        boolean[] ziel = new boolean[punkte.length];
        for (int y = 0; y < hoehe; y++) {
            for (int x = 0; x < breite; x++) {
                ziel[x * hoehe + y] = punkte[y * breite + x];
            }
        }
        return ziel;
    }

    private static List<Rechteck> flecken(boolean[] punkte, int breite, int hoehe) {
        return gebiete(punkte, breite, hoehe).stream().map(Gebiet::kasten).toList();
    }

    private record Gebiet(Rechteck kasten, int punkte) {}

    /** Zusammenhängende Gebiete. Über Eck hängt nichts zusammen, sonst liefe eine Zelle durch schräge Linien aus. */
    private static List<Gebiet> gebiete(boolean[] punkte, int breite, int hoehe) {
        List<Gebiet> gebiete = new ArrayList<>();
        boolean[] offen = punkte.clone();
        int[] stapel = new int[1024];
        for (int start = 0; start < offen.length; start++) {
            if (!offen[start]) {
                continue;
            }
            int links = breite;
            int oben = hoehe;
            int rechts = 0;
            int unten = 0;
            int anzahl = 0;
            int voll = 0;
            stapel[voll++] = start;
            offen[start] = false;
            while (voll > 0) {
                int i = stapel[--voll];
                int x = i % breite;
                int y = i / breite;
                links = Math.min(links, x);
                rechts = Math.max(rechts, x + 1);
                oben = Math.min(oben, y);
                unten = Math.max(unten, y + 1);
                anzahl++;
                if (voll + 4 > stapel.length) {
                    stapel = Arrays.copyOf(stapel, 2 * stapel.length);
                }
                if (x > 0 && offen[i - 1]) {
                    offen[i - 1] = false;
                    stapel[voll++] = i - 1;
                }
                if (x < breite - 1 && offen[i + 1]) {
                    offen[i + 1] = false;
                    stapel[voll++] = i + 1;
                }
                if (y > 0 && offen[i - breite]) {
                    offen[i - breite] = false;
                    stapel[voll++] = i - breite;
                }
                if (y < hoehe - 1 && offen[i + breite]) {
                    offen[i + breite] = false;
                    stapel[voll++] = i + breite;
                }
            }
            gebiete.add(new Gebiet(new Rechteck(links, oben, rechts, unten), anzahl));
        }
        return gebiete;
    }
}
