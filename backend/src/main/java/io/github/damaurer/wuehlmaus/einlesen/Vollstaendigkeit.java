package io.github.damaurer.wuehlmaus.einlesen;

import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import io.github.damaurer.wuehlmaus.ablage.Dateiquelle;
import io.github.damaurer.wuehlmaus.ablage.Eintrag;
import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * Ob einer Datei das Ende fehlt.
 *
 * <p>Ein Scanner kann minutenlang mitten in einer Datei stehen bleiben, etwa zwischen zwei Seiten. Größe und
 * Zeitpunkt ändern sich dann nicht. Viele Formate haben aber ein festes Ende, daran fällt es auf.
 */
final class Vollstaendigkeit {

    private static final int ANFANG = 16;

    /** Hinter dem eigentlichen Ende hängen manche Programme noch etwas an. */
    private static final int ENDE = 1024;

    /** Hinter dem Verzeichnis eines ZIP-Archivs darf noch ein Kommentar dieser Länge stehen. */
    private static final int ENDE_ZIP = 22 + 0xFFFF;

    private static final byte[] PDF = zeichen("%PDF-");
    private static final byte[] PDF_ENDE = zeichen("%%EOF");
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G'};
    private static final byte[] PNG_ENDE = zeichen("IEND");
    private static final byte[] ZIP = {'P', 'K', 3, 4};
    private static final byte[] ZIP_ENDE = {'P', 'K', 5, 6};
    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
    private static final byte[] JPEG_ENDE = {(byte) 0xFF, (byte) 0xD9};
    private static final byte[] TIFF_KLEIN = {'I', 'I', 42, 0};
    private static final byte[] TIFF_GROSS = {'M', 'M', 0, 42};

    private Vollstaendigkeit() {}

    /** Im Zweifel fehlt nichts: Was kein erkennbares Ende hat, zählt als vollständig. */
    static boolean fehltDasEnde(Dateiquelle quelle, Eintrag.Datei datei) throws IOException {
        byte[] anfang = teil(quelle, datei.pfad(), 0, ANFANG);
        if (beginnt(anfang, new byte[ANFANG])) {
            return true; // Der Platz ist schon reserviert, der Inhalt kommt noch.
        }
        if (beginnt(anfang, PDF)) {
            return !enthaelt(ende(quelle, datei, ENDE), PDF_ENDE);
        }
        if (beginnt(anfang, PNG)) {
            return !enthaelt(ende(quelle, datei, ENDE), PNG_ENDE);
        }
        if (beginnt(anfang, ZIP)) {
            return !enthaelt(ende(quelle, datei, ENDE_ZIP), ZIP_ENDE);
        }
        if (beginnt(anfang, JPEG)) {
            return !enthaelt(ende(quelle, datei, ENDE), JPEG_ENDE) && !bildEndet(quelle, datei.pfad());
        }
        if (beginnt(anfang, TIFF_KLEIN) || beginnt(anfang, TIFF_GROSS)) {
            // Wo die erste Seite beschrieben ist, trägt ein Programm meist erst zum Schluss ein.
            long verzeichnis = Integer.toUnsignedLong(ByteBuffer.wrap(anfang)
                    .order(anfang[0] == 'I' ? ByteOrder.LITTLE_ENDIAN : ByteOrder.BIG_ENDIAN)
                    .getInt(4));
            return verzeichnis == 0 || verzeichnis >= datei.groesse();
        }
        return false;
    }

    /**
     * Manche Handys hängen an ein Foto noch ein kurzes Video. Dann steht das Ende des Bildes weiter vorn, und es
     * hilft nur, das Foto bis dorthin zu lesen.
     */
    private static boolean bildEndet(Dateiquelle quelle, Ablagepfad pfad) throws IOException {
        try (InputStream inhalt = new BufferedInputStream(quelle.lies(pfad))) {
            inhalt.skipNBytes(2);
            // Ein eingebettetes Vorschaubild hat sein eigenes Ende, deshalb zählen erst die Bilddaten.
            int art = 0;
            while (art != 0xDA) {
                int marke = inhalt.read();
                if (marke < 0) {
                    return false;
                }
                if (marke != 0xFF) {
                    return true; // Kein gewöhnliches JPEG, darüber lässt sich nichts sagen.
                }
                do {
                    art = inhalt.read();
                } while (art == 0xFF);
                int laenge = inhalt.read() << 8 | inhalt.read();
                if (laenge < 2) {
                    return false;
                }
                inhalt.skipNBytes(laenge - 2);
            }
            int vorher = 0;
            for (int jetzt = inhalt.read(); jetzt >= 0; jetzt = inhalt.read()) {
                if (vorher == 0xFF && jetzt == 0xD9) {
                    return true;
                }
                vorher = jetzt;
            }
            return false;
        } catch (EOFException e) {
            return false;
        }
    }

    private static byte[] ende(Dateiquelle quelle, Eintrag.Datei datei, int hoechstens) throws IOException {
        return teil(quelle, datei.pfad(), Math.max(0, datei.groesse() - hoechstens), hoechstens);
    }

    private static byte[] teil(Dateiquelle quelle, Ablagepfad pfad, long ab, int hoechstens) throws IOException {
        try (InputStream inhalt = quelle.lies(pfad)) {
            inhalt.skipNBytes(ab);
            return inhalt.readNBytes(hoechstens);
        } catch (EOFException e) {
            return new byte[0]; // Sie ist gerade kürzer geworden.
        }
    }

    private static boolean beginnt(byte[] inhalt, byte[] womit) {
        return inhalt.length >= womit.length && stehtAb(inhalt, 0, womit);
    }

    private static boolean enthaelt(byte[] inhalt, byte[] gesucht) {
        for (int ab = inhalt.length - gesucht.length; ab >= 0; ab--) {
            if (stehtAb(inhalt, ab, gesucht)) {
                return true;
            }
        }
        return false;
    }

    private static boolean stehtAb(byte[] inhalt, int ab, byte[] gesucht) {
        for (int i = 0; i < gesucht.length; i++) {
            if (inhalt[ab + i] != gesucht[i]) {
                return false;
            }
        }
        return true;
    }

    private static byte[] zeichen(String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }
}
