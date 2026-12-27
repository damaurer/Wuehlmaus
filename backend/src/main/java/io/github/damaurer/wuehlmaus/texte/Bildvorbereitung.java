package io.github.damaurer.wuehlmaus.texte;

import java.util.Arrays;

/**
 * Macht aus einem Scan oder Foto ein Bild, das sich gut lesen lässt: gleichmäßig weißes Papier, dunkle
 * Schrift und waagerechte Zeilen. Merkt sich, welcher Punkt woher kommt, damit sich die Lage der Wörter
 * auf das ursprüngliche Bild übertragen lässt.
 */
final class Bildvorbereitung {

    /** Kleinere Schrift wird auf diese Höhe vergrößert, in Pixeln. */
    private static final int BUCHSTABENHOEHE = 24;

    private static final double VERGROESSERUNG_HOECHSTENS = 3;

    /** Größer wird kein Bild gemacht, sonst reicht der Speicher nicht. */
    private static final int PUNKTE_HOECHSTENS = 30_000_000;

    /** Der Untergrund wird in Feldern von etwa einem Zweihundertstel der langen Seite gemessen. */
    private static final int FELDER = 200;

    /** So viele Felder in jede Richtung bestimmen den Untergrund mit. */
    private static final int NACHBARN = 4;

    /** Halbe Breite einer farbigen Fläche in Feldern. Schmalere Balken liest Tesseract selbst richtig. */
    private static final int FLAECHE_MINDESTENS = 5;

    /** So weit entfernt darf das Hellere höchstens sein, im Vergleich zu dem eine Fläche dunkel ist. */
    private static final int FLAECHE_RINGSUM = 12;

    /** Auf Schwarz wäre sonst jedes Rauschen Schrift. */
    private static final int UNTERGRUND_MINDESTENS = 40;

    /** So viel heller als der Untergrund muss helle Schrift sein. */
    private static final float HELLE_SCHRIFT_MINDESTENS = 1.25f;

    /** Heller als dieser Anteil des Papiers ist keine Schrift. */
    private static final float SCHRIFT_HOECHSTENS = 0.72f;

    private static final int SUCHBREITE = 1000;
    private static final double SCHRAEGE_HOECHSTENS = 0.21; // 12 Grad

    /** Weniger dunkle Punkte sagen nichts über die Lage der Zeilen. */
    private static final int GENUG_PUNKTE = 500;

    /** @param x von links @param y von oben, beides in Pixeln */
    record Punkt(double x, double y) {}

    /**
     * Wie das fertige Bild aus dem ursprünglichen entstanden ist.
     *
     * @param schraege Steigung der Zeilen in der Mitte des Bildes
     * @param faecher wie sich die Steigung je Pixel nach unten ändert. Bei Fotos laufen Zeilen auseinander.
     */
    record Lage(int breite, int hoehe, double massstab, double schraege, double faecher) {

        /** Woher ein Punkt des fertigen Bildes stammt. */
        Punkt ursprung(double x, double y) {
            double u = x / massstab - breite / 2.0;
            double v = y / massstab - hoehe / 2.0;
            return new Punkt(u - v * schraege + breite / 2.0, v + u * (schraege + faecher * v) + hoehe / 2.0);
        }
    }

    record Vorbereitet(Graubild bild, Lage lage) {}

    private Bildvorbereitung() {}

    /**
     * @param bild aufrecht bis auf wenige Grad
     * @param buchstabenhoehe in Pixeln, 0 ohne Schrift
     */
    static Vorbereitet richteAus(Graubild bild, int buchstabenhoehe) {
        double massstab = buchstabenhoehe == 0
                ? 1
                : Math.clamp((double) BUCHSTABENHOEHE / buchstabenhoehe, 1, VERGROESSERUNG_HOECHSTENS);
        massstab = Math.clamp(Math.sqrt((double) PUNKTE_HOECHSTENS / bild.punkte().length), 1, massstab);
        double[] zeilen = sucheZeilen(bild);
        Lage lage = new Lage(bild.breite(), bild.hoehe(), massstab, zeilen[0], zeilen[1]);
        Graubild ziel =
                new Graubild((int) Math.round(bild.breite() * massstab), (int) Math.round(bild.hoehe() * massstab));
        for (int y = 0; y < ziel.hoehe(); y++) {
            for (int x = 0; x < ziel.breite(); x++) {
                Punkt von = lage.ursprung(x + 0.5, y + 0.5);
                ziel.punkte()[y * ziel.breite() + x] =
                        (byte) Math.round(zwischenwert(bild, von.x() - 0.5, von.y() - 0.5));
            }
        }
        return new Vorbereitet(ziel, lage);
    }

    /** Neben dem Bild ist Papier. */
    private static float zwischenwert(Graubild bild, double x, double y) {
        if (x < 0 || y < 0 || x > bild.breite() - 1 || y > bild.hoehe() - 1) {
            return 255;
        }
        int links = Math.min((int) x, Math.max(0, bild.breite() - 2));
        int oben = Math.min((int) y, Math.max(0, bild.hoehe() - 2));
        int rechts = Math.min(links + 1, bild.breite() - 1);
        int unten = Math.min(oben + 1, bild.hoehe() - 1);
        float a = (float) (x - links);
        float b = (float) (y - oben);
        return (bild.wert(links, oben) * (1 - a) + bild.wert(rechts, oben) * a) * (1 - b)
                + (bild.wert(links, unten) * (1 - a) + bild.wert(rechts, unten) * a) * b;
    }

    /**
     * Vergleicht jeden Punkt mit der Farbe des Untergrunds um ihn herum. Danach ist Papier überall weiß,
     * auch im Schatten und auf vergilbten Seiten, und Schrift überall dunkel, auch weiße auf farbigen
     * Balken.
     */
    static Graubild gleicheLichtAus(Graubild bild) {
        int feld = Math.max(8, Math.max(bild.breite(), bild.hoehe()) / FELDER);
        int spalten = Math.ceilDiv(bild.breite(), feld);
        int zeilen = Math.ceilDiv(bild.hoehe(), feld);
        Graubild untergrund = untergrund(bild, feld, spalten, zeilen);

        Graubild ziel = new Graubild(bild.breite(), bild.hoehe());
        for (int y = 0; y < bild.hoehe(); y++) {
            float v = Math.clamp((y + 0.5f) / feld - 0.5f, 0, zeilen - 1);
            for (int x = 0; x < bild.breite(); x++) {
                float u = Math.clamp((x + 0.5f) / feld - 0.5f, 0, spalten - 1);
                float hell = Math.max(UNTERGRUND_MINDESTENS, zwischenwert(untergrund, u, v));
                float anteil = bild.wert(x, y) / hell;
                if (anteil > HELLE_SCHRIFT_MINDESTENS) {
                    anteil = 1 / anteil;
                }
                ziel.punkte()[y * bild.breite() + x] = (byte) Math.min(255, Math.round(255 * anteil));
            }
        }
        return ziel;
    }

    /** Die Helligkeit des Untergrunds, ein Punkt je Feld. */
    private static Graubild untergrund(Graubild bild, int feld, int spalten, int zeilen) {
        Graubild helle = new Graubild(spalten, zeilen);
        Graubild mittlere = new Graubild(spalten, zeilen);
        for (int z = 0; z < zeilen; z++) {
            for (int s = 0; s < spalten; s++) {
                int stelle = z * spalten + s;
                // Schrift bedeckt fast immer weniger als vier Fünftel eines Feldes.
                helle.punkte()[stelle] = (byte) helligkeit(bild, s * feld, z * feld, feld, 0.8);
                mittlere.punkte()[stelle] = (byte) helligkeit(bild, s * feld, z * feld, feld, 0.5);
            }
        }
        // Erst das Hellste, dann das Dunkelste der Nachbarn: Auch unter dicken Buchstaben ist dann Papier.
        Graubild papier = dunkelste(hellste(helle, NACHBARN), NACHBARN);

        // Auf großen farbigen Flächen steht die Schrift oft hell auf dunkel. Dort gilt die Farbe der Fläche.
        Graubild flaechen = umgebung(mittlere, NACHBARN, 0.5);
        Graubild ringsum = hellste(helle, FLAECHE_RINGSUM);
        Graubild dunkel = new Graubild(spalten, zeilen);
        for (int i = 0; i < dunkel.punkte().length; i++) {
            boolean dunkler = (flaechen.punkte()[i] & 255) * HELLE_SCHRIFT_MINDESTENS < (ringsum.punkte()[i] & 255);
            dunkel.punkte()[i] = (byte) (dunkler ? 255 : 0);
        }
        Graubild gross = hellste(dunkelste(dunkel, FLAECHE_MINDESTENS), FLAECHE_MINDESTENS);
        for (int i = 0; i < papier.punkte().length; i++) {
            if (gross.punkte()[i] != 0) {
                papier.punkte()[i] = flaechen.punkte()[i];
            }
        }
        return papier;
    }

    /** @param anteil so viele Punkte des Feldes sind höchstens so hell wie das Ergebnis */
    private static int helligkeit(Graubild bild, int links, int oben, int feld, double anteil) {
        int[] anzahl = new int[256];
        int rechts = Math.min(links + feld, bild.breite());
        int unten = Math.min(oben + feld, bild.hoehe());
        for (int y = oben; y < unten; y++) {
            for (int x = links; x < rechts; x++) {
                anzahl[bild.wert(x, y)]++;
            }
        }
        int rest = (int) ((rechts - links) * (unten - oben) * (1 - anteil));
        int wert = 255;
        while (wert > 0 && (rest -= anzahl[wert]) >= 0) {
            wert--;
        }
        return wert;
    }

    private static Graubild hellste(Graubild felder, int weite) {
        return umgebung(felder, weite, 1);
    }

    private static Graubild dunkelste(Graubild felder, int weite) {
        return umgebung(felder, weite, 0);
    }

    /** @param rang welcher der nach Helligkeit sortierten Nachbarn zählt, von 0 bis 1 */
    private static Graubild umgebung(Graubild felder, int weite, double rang) {
        Graubild ziel = new Graubild(felder.breite(), felder.hoehe());
        int[] nachbarn = new int[(2 * weite + 1) * (2 * weite + 1)];
        for (int y = 0; y < felder.hoehe(); y++) {
            for (int x = 0; x < felder.breite(); x++) {
                int anzahl = 0;
                for (int j = Math.max(0, y - weite); j <= Math.min(felder.hoehe() - 1, y + weite); j++) {
                    for (int i = Math.max(0, x - weite); i <= Math.min(felder.breite() - 1, x + weite); i++) {
                        nachbarn[anzahl++] = felder.wert(i, j);
                    }
                }
                Arrays.sort(nachbarn, 0, anzahl);
                ziel.punkte()[y * felder.breite() + x] = (byte) nachbarn[(int) ((anzahl - 1) * rang)];
            }
        }
        return ziel;
    }

    /**
     * Sucht die Steigung, bei der sich die dunklen Punkte am deutlichsten in Zeilen sammeln.
     *
     * @return Steigung in der Mitte und ihre Änderung je Pixel nach unten
     */
    private static double[] sucheZeilen(Graubild bild) {
        int schritt = Math.max(1, bild.breite() / SUCHBREITE);
        int breite = bild.breite() / schritt;
        int hoehe = bild.hoehe() / schritt;
        float[] xs = new float[breite * hoehe];
        float[] ys = new float[breite * hoehe];
        int anzahl = 0;
        for (int y = 0; y < hoehe; y++) {
            for (int x = 0; x < breite; x++) {
                if (bild.wert(x * schritt, y * schritt) < 255 * SCHRIFT_HOECHSTENS) {
                    xs[anzahl] = x - breite / 2f;
                    ys[anzahl++] = y - hoehe / 2f;
                }
            }
        }
        if (anzahl < GENUG_PUNKTE) {
            return new double[] {0, 0};
        }
        int[] zeilen = new int[hoehe + breite];
        double schraege = 0;
        double faecher = 0;
        double weite = SCHRAEGE_HOECHSTENS;
        double beste = schaerfe(xs, ys, anzahl, 0, 0, zeilen);
        // Erst grob nur die Steigung, dann beides immer feiner.
        for (double feinheit = 0.01; feinheit > 0.0004; weite = feinheit, feinheit /= 4) {
            double mitteSchraege = schraege;
            double mitteFaecher = faecher;
            boolean grob = feinheit == 0.01;
            double faecherWeite = grob ? 0 : 4 * feinheit;
            for (double s = mitteSchraege - weite; s <= mitteSchraege + weite; s += feinheit) {
                for (double f = -faecherWeite; f <= faecherWeite; f += feinheit) {
                    double jePixel = mitteFaecher + f / (hoehe / 2.0);
                    double wert = schaerfe(xs, ys, anzahl, s, jePixel, zeilen);
                    if (wert > beste) {
                        beste = wert;
                        schraege = s;
                        faecher = jePixel;
                    }
                }
            }
        }
        return new double[] {schraege, faecher / schritt};
    }

    private static double schaerfe(float[] xs, float[] ys, int anzahl, double schraege, double faecher, int[] zeilen) {
        Arrays.fill(zeilen, 0);
        float mitte = zeilen.length / 2f;
        for (int i = 0; i < anzahl; i++) {
            // Umkehrung von Lage.ursprung, für kleine Steigungen genau genug
            double y = (ys[i] - xs[i] * schraege) / (1 + xs[i] * faecher);
            int zeile = (int) (y + mitte);
            if (zeile >= 0 && zeile < zeilen.length) {
                zeilen[zeile]++;
            }
        }
        double summe = 0;
        for (int i = 1; i < zeilen.length; i++) {
            double unterschied = zeilen[i] - zeilen[i - 1];
            summe += unterschied * unterschied;
        }
        return summe;
    }
}
