package io.github.damaurer.wuehlmaus.texte;

import java.util.Arrays;

/**
 * Ein Bild, auf dem möglichst nur noch Schrift ist: Verstärkt blasse Schrift und entfernt Staub,
 * Streifen und dunkle Ränder.
 *
 * @param buchstabenhoehe Median in Pixeln, 0 ohne Schrift
 * @param buchstaben Zahl der Flecken, die Buchstaben sein könnten
 */
record Schriftbild(Graubild bild, int buchstabenhoehe, int buchstaben) {

    private static final int SCHRIFT = 30;
    private static final int SCHWELLE_MINDESTENS = 90;
    private static final int SCHWELLE_HOECHSTENS = 215;

    /** Kleinere zusammenhängende Flecken sind keine Buchstaben, höchstens Punkte. */
    private static final int BUCHSTABE_MINDESTENS = 8;

    /** So viel der Seite muss ein Strich durchziehen. */
    private static final double STRICH_ANTEIL = 0.4;

    private static final int STRICH_BREITE = 10;

    /** Seine Ränder sind blasser, aber auch noch dunkel. */
    private static final int STRICH_SAUM = 3;

    /** @param bild mit überall weißem Papier, wird verändert */
    static Schriftbild aus(Graubild bild) {
        Graubild ohneSenkrechte = entferneStreifen(bild).gedreht(1);
        return new Suche(entferneStreifen(ohneSenkrechte).gedreht(3)).bereinige();
    }

    /**
     * Ein Staubkorn auf der Zeile eines Scanners zieht einen senkrechten Strich durch die ganze Seite. Er
     * wird aus den Spalten daneben überbrückt, damit Buchstaben darunter lesbar bleiben. Ändert {@code bild}.
     */
    private static Graubild entferneStreifen(Graubild bild) {
        int schwelle = schwelle(bild);
        int breite = bild.breite();
        boolean[] strich = new boolean[breite];
        for (int x = 0; x < breite; x++) {
            int dunkle = 0;
            for (int y = 0; y < bild.hoehe(); y++) {
                if (bild.wert(x, y) < schwelle) {
                    dunkle++;
                }
            }
            strich[x] = dunkle > bild.hoehe() * STRICH_ANTEIL;
        }
        for (int x = 0; x < breite; x++) {
            if (!strich[x]) {
                continue;
            }
            int ende = x;
            while (ende < breite && strich[ende]) {
                ende++;
            }
            int links = x - 1 - STRICH_SAUM;
            int rechts = ende + STRICH_SAUM;
            if (ende - x <= STRICH_BREITE && links >= 0 && rechts < breite) {
                for (int y = 0; y < bild.hoehe(); y++) {
                    int a = bild.wert(links, y);
                    int b = bild.wert(rechts, y);
                    for (int i = links + 1; i < rechts; i++) {
                        bild.punkte()[y * breite + i] = (byte) (a + (b - a) * (i - links) / (rechts - links));
                    }
                }
            }
            x = ende;
        }
        return bild;
    }

    /** Teilt nach Otsu: Die Helligkeiten beiderseits der Schwelle sollen je für sich möglichst gleich sein. */
    private static int schwelle(Graubild bild) {
        long[] anzahl = new long[256];
        for (byte punkt : bild.punkte()) {
            anzahl[punkt & 255]++;
        }
        double gesamt = 0;
        for (int i = 0; i < 256; i++) {
            gesamt += (double) i * anzahl[i];
        }
        double dunkle = 0;
        double summe = 0;
        double beste = -1;
        int schwelle = SCHWELLE_MINDESTENS;
        for (int i = 0; i < SCHWELLE_HOECHSTENS; i++) {
            dunkle += anzahl[i];
            summe += (double) i * anzahl[i];
            double helle = bild.punkte().length - dunkle;
            if (i < SCHWELLE_MINDESTENS || dunkle == 0 || helle == 0) {
                continue;
            }
            double abstand = summe / dunkle - (gesamt - summe) / helle;
            double wert = dunkle * helle * abstand * abstand;
            if (wert > beste) {
                beste = wert;
                schwelle = i + 1;
            }
        }
        return schwelle;
    }

    /** Findet zusammenhängende dunkle Flecken und entscheidet, welche Schrift sind. */
    private static final class Suche {

        private final Graubild bild;
        private final int schwelle;

        /** Für jeden Punkt der erste Punkt seines Flecks, -1 bei Papier. */
        private final int[] fleck;

        Suche(Graubild bild) {
            this.bild = bild;
            schwelle = schwelle(bild);
            fleck = new int[bild.punkte().length];
        }

        Schriftbild bereinige() {
            verbinde();
            Flecken flecken = vermiss();
            int hoehe = flecken.buchstabenhoehe();
            boolean[] weg = flecken.stoerungen(hoehe);
            long summe = 0;
            long anzahl = 0;
            for (int i = 0; i < fleck.length; i++) {
                if (fleck[i] >= 0 && !weg[fleck[i]]) {
                    summe += bild.punkte()[i] & 255;
                    anzahl++;
                }
            }
            double dunkel = anzahl == 0 ? 0 : (double) summe / anzahl;
            double weiss = (schwelle + 255) / 2.0; // Rauschen des Papiers liegt darüber
            double faktor = (255.0 - SCHRIFT) / Math.max(1, weiss - dunkel);
            Graubild ziel = new Graubild(bild.breite(), bild.hoehe());
            for (int i = 0; i < fleck.length; i++) {
                ziel.punkte()[i] = fleck[i] >= 0 && weg[fleck[i]]
                        ? (byte) 255
                        : (byte) Math.clamp(Math.round(SCHRIFT + ((bild.punkte()[i] & 255) - dunkel) * faktor), 0, 255);
            }
            return new Schriftbild(ziel, hoehe, flecken.zaehleBuchstaben(weg));
        }

        /** Verbindet benachbarte dunkle Punkte, auch über Eck, zu Flecken. */
        private void verbinde() {
            int b = bild.breite();
            for (int y = 0; y < bild.hoehe(); y++) {
                for (int x = 0; x < b; x++) {
                    int i = y * b + x;
                    if (bild.wert(x, y) >= schwelle) {
                        fleck[i] = -1;
                        continue;
                    }
                    fleck[i] = i;
                    if (x > 0) {
                        vereine(i, i - 1);
                    }
                    if (y > 0) {
                        vereine(i, i - b);
                        if (x > 0) {
                            vereine(i, i - b - 1);
                        }
                        if (x < b - 1) {
                            vereine(i, i - b + 1);
                        }
                    }
                }
            }
            for (int i = 0; i < fleck.length; i++) {
                if (fleck[i] >= 0) {
                    fleck[i] = anfang(i);
                }
            }
        }

        private void vereine(int a, int b) {
            if (fleck[b] < 0) {
                return;
            }
            int x = anfang(a);
            int y = anfang(b);
            fleck[Math.max(x, y)] = Math.min(x, y);
        }

        private int anfang(int i) {
            while (fleck[i] != i) {
                fleck[i] = fleck[fleck[i]];
                i = fleck[i];
            }
            return i;
        }

        private Flecken vermiss() {
            int[] nummer = new int[fleck.length];
            int anzahl = 0;
            for (int i = 0; i < fleck.length; i++) {
                if (fleck[i] == i) {
                    nummer[i] = anzahl++;
                }
            }
            Flecken flecken = new Flecken(anzahl);
            for (int i = 0; i < fleck.length; i++) {
                if (fleck[i] >= 0) {
                    flecken.nimm(nummer[fleck[i]], i % bild.breite(), i / bild.breite());
                    fleck[i] = nummer[fleck[i]]; // ab hier die laufende Nummer; der Anfang liegt immer davor
                }
            }
            return flecken;
        }

        /** Größe und Lage aller Flecken */
        private final class Flecken {

            private final int[] links;
            private final int[] oben;
            private final int[] rechts;
            private final int[] unten;

            Flecken(int anzahl) {
                links = new int[anzahl];
                oben = new int[anzahl];
                rechts = new int[anzahl];
                unten = new int[anzahl];
                Arrays.fill(links, Integer.MAX_VALUE);
                Arrays.fill(oben, Integer.MAX_VALUE);
            }

            void nimm(int f, int x, int y) {
                links[f] = Math.min(links[f], x);
                oben[f] = Math.min(oben[f], y);
                rechts[f] = Math.max(rechts[f], x + 1);
                unten[f] = Math.max(unten[f], y + 1);
            }

            private int hoehe(int f) {
                return unten[f] - oben[f];
            }

            private int breite(int f) {
                return rechts[f] - links[f];
            }

            int buchstabenhoehe() {
                int groesste = Math.max(BUCHSTABE_MINDESTENS, bild.hoehe() / 20);
                int[] hoehen = new int[links.length];
                int anzahl = 0;
                for (int f = 0; f < links.length; f++) {
                    if (hoehe(f) >= BUCHSTABE_MINDESTENS && hoehe(f) <= groesste && breite(f) <= 4 * groesste) {
                        hoehen[anzahl++] = hoehe(f);
                    }
                }
                Arrays.sort(hoehen, 0, anzahl);
                return anzahl == 0 ? 0 : hoehen[anzahl / 2];
            }

            int zaehleBuchstaben(boolean[] weg) {
                int anzahl = 0;
                for (int f = 0; f < links.length; f++) {
                    if (!weg[f] && hoehe(f) >= BUCHSTABE_MINDESTENS) {
                        anzahl++;
                    }
                }
                return anzahl;
            }

            /** Ränder, Streifen und Staub. Ein Punkt neben einem Buchstaben gehört zur Schrift. */
            boolean[] stoerungen(int hoehe) {
                boolean[] weg = new boolean[links.length];
                if (hoehe == 0) {
                    return weg;
                }
                int klein = Math.max(BUCHSTABE_MINDESTENS, hoehe / 2);
                int kachel = 2 * hoehe;
                int spalten = Math.ceilDiv(bild.breite(), kachel);
                boolean[] schrift = new boolean[spalten * Math.ceilDiv(bild.hoehe(), kachel)];
                for (int f = 0; f < links.length; f++) {
                    boolean amRand =
                            links[f] == 0 || oben[f] == 0 || rechts[f] == bild.breite() || unten[f] == bild.hoehe();
                    boolean gross = hoehe(f) > 8 * hoehe || breite(f) > 8 * hoehe;
                    boolean streifen = hoehe(f) > 8 * hoehe && breite(f) < hoehe;
                    weg[f] = amRand && gross || streifen;
                    if (!weg[f] && Math.max(hoehe(f), breite(f)) >= klein && !gross) {
                        for (int z = oben[f] / kachel; z <= (unten[f] - 1) / kachel; z++) {
                            for (int s = links[f] / kachel; s <= (rechts[f] - 1) / kachel; s++) {
                                schrift[z * spalten + s] = true;
                            }
                        }
                    }
                }
                for (int f = 0; f < links.length; f++) {
                    if (!weg[f] && Math.max(hoehe(f), breite(f)) < klein) {
                        weg[f] = !inDerNaehe(schrift, spalten, kachel, f, hoehe);
                    }
                }
                return weg;
            }

            private boolean inDerNaehe(boolean[] schrift, int spalten, int kachel, int f, int weite) {
                int zeilen = schrift.length / spalten;
                for (int z = Math.max(0, oben[f] - weite) / kachel;
                        z <= Math.min(zeilen - 1, (unten[f] + weite) / kachel);
                        z++) {
                    for (int s = Math.max(0, links[f] - weite) / kachel;
                            s <= Math.min(spalten - 1, (rechts[f] + weite) / kachel);
                            s++) {
                        if (schrift[z * spalten + s]) {
                            return true;
                        }
                    }
                }
                return false;
            }
        }
    }
}
