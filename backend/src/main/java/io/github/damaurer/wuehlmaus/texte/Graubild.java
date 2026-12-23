package io.github.damaurer.wuehlmaus.texte;

import java.awt.image.BufferedImage;
import java.awt.image.ComponentColorModel;
import java.awt.image.Raster;

/** Ein Bild in Graustufen, ein Byte je Punkt, zeilenweise von links oben. */
record Graubild(int breite, int hoehe, byte[] punkte) {

    Graubild {
        if (punkte.length != breite * hoehe) {
            throw new IllegalArgumentException("Größe und Punkte passen nicht zusammen");
        }
    }

    Graubild(int breite, int hoehe) {
        this(breite, hoehe, new byte[breite * hoehe]);
    }

    /**
     * Durchsichtiges wird weiß wie Papier. Rechnet selbst um, denn Java hellt dunkle Farben beim Zeichnen
     * in Graustufen auf, und Schrift hebt sich dann schlechter ab.
     */
    static Graubild aus(BufferedImage bild) {
        Graubild ziel = new Graubild(bild.getWidth(), bild.getHeight());
        Raster raster = bild.getRaster();
        if (raster.getNumBands() == 1 && bild.getColorModel() instanceof ComponentColorModel farben) {
            int bits = farben.getComponentSize(0);
            int[] zeile = new int[ziel.breite];
            for (int y = 0; y < ziel.hoehe; y++) {
                raster.getSamples(0, y, ziel.breite, 1, 0, zeile);
                for (int x = 0; x < ziel.breite; x++) {
                    ziel.punkte[y * ziel.breite + x] = (byte) (bits > 8 ? zeile[x] >> bits - 8 : zeile[x]);
                }
            }
            return ziel;
        }
        int[] zeile = new int[ziel.breite];
        for (int y = 0; y < ziel.hoehe; y++) {
            bild.getRGB(0, y, ziel.breite, 1, zeile, 0, ziel.breite);
            for (int x = 0; x < ziel.breite; x++) {
                ziel.punkte[y * ziel.breite + x] = (byte) helligkeit(zeile[x]);
            }
        }
        return ziel;
    }

    private static int helligkeit(int argb) {
        int deckung = argb >>> 24;
        int hell = (299 * (argb >> 16 & 255) + 587 * (argb >> 8 & 255) + 114 * (argb & 255)) / 1000;
        return (hell * deckung + 255 * (255 - deckung)) / 255;
    }

    int wert(int x, int y) {
        return punkte[y * breite + x] & 255;
    }

    /** Dreht im Uhrzeigersinn. */
    Graubild gedreht(int viertel) {
        int v = Math.floorMod(viertel, 4);
        if (v == 0) {
            return this;
        }
        Graubild ziel = v == 2 ? new Graubild(breite, hoehe) : new Graubild(hoehe, breite);
        for (int y = 0; y < hoehe; y++) {
            for (int x = 0; x < breite; x++) {
                int stelle = switch (v) {
                    case 1 -> x * hoehe + hoehe - 1 - y;
                    case 2 -> (hoehe - 1 - y) * breite + breite - 1 - x;
                    default -> (breite - 1 - x) * hoehe + y;
                };
                ziel.punkte[stelle] = punkte[y * breite + x];
            }
        }
        return ziel;
    }

    /** Vertauscht links und rechts. */
    Graubild gespiegelt() {
        Graubild ziel = new Graubild(breite, hoehe);
        for (int y = 0; y < hoehe; y++) {
            for (int x = 0; x < breite; x++) {
                ziel.punkte[y * breite + breite - 1 - x] = punkte[y * breite + x];
            }
        }
        return ziel;
    }
}
