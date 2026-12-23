package io.github.damaurer.wuehlmaus.texte;

import io.github.damaurer.wuehlmaus.texte.Lesung.Ergebnis;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Set;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.poi.EncryptedDocumentException;
import org.apache.tika.io.TikaInputStream;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.metadata.TikaCoreProperties;
import org.apache.tika.mime.MediaType;
import org.apache.tika.mime.MediaTypeRegistry;
import org.apache.tika.parser.AutoDetectParser;
import org.apache.tika.parser.ParseContext;
import org.jspecify.annotations.Nullable;

/**
 * Erkennt das Format am Inhalt und liest den Text. Führt nichts aus, was in der Datei steckt, weder
 * Makros noch Skripte.
 */
final class Dateileser {

    private static final MediaType PDF = MediaType.application("pdf");

    private static final MediaType TIFF = MediaType.image("tiff");

    private final AutoDetectParser parser = new AutoDetectParser();
    private final MediaTypeRegistry formate = parser.getMediaTypeRegistry();
    private final Set<MediaType> lesbare = parser.getSupportedTypes(new ParseContext());

    private final Seitenerkennung seitenerkennung = new Seitenerkennung(new Tesseract());

    Dateileser() {
        Umwandler.melde();
    }

    /** @param name hilft beim Erkennen, wenn der Inhalt allein nicht eindeutig ist */
    Lesung lies(Path datei, String name) {
        String mime = null;
        Metadata angaben = new Metadata();
        angaben.set(TikaCoreProperties.RESOURCE_NAME_KEY, name);
        try (TikaInputStream inhalt = TikaInputStream.get(datei, angaben)) {
            MediaType format = format(inhalt, angaben);
            mime = format.toString();
            Textsammler sammler = new Textsammler();
            byte[] vorschau = null;
            if (formate.isInstanceOf(format, PDF)) {
                vorschau = PdfLeser.lies(datei, sammler);
            } else if (format.getType().equals("image")) {
                nimmBilder(format.equals(TIFF) ? Seitenbild.zaehleSeiten(datei) : 1, sammler);
                vorschau = vorschau(datei);
            } else if (lesbar(format)) {
                StrukturLeser.lies(inhalt, angaben, parser, sammler);
            } else {
                return Lesung.ohneText(Ergebnis.UNBEKANNT, mime);
            }
            return new Lesung(Ergebnis.GELESEN, mime, sammler.unvollstaendig(), sammler.seiten(), vorschau);
        } catch (Exception | StackOverflowError e) {
            return Lesung.ohneText(geschuetzt(e) ? Ergebnis.PASSWORT : Ergebnis.BESCHAEDIGT, mime);
        }
    }

    /**
     * Erkennt den Text auf dem Bild einer Seite.
     *
     * @param nr so, wie {@link #lies} die Seiten gezählt hat
     */
    Erkennung erkenne(Path datei, String name, int nr) {
        Metadata angaben = new Metadata();
        angaben.set(TikaCoreProperties.RESOURCE_NAME_KEY, name);
        try (TikaInputStream inhalt = TikaInputStream.get(datei, angaben)) {
            boolean pdf = istPdf(inhalt, angaben);
            return seitenerkennung.erkenne(pdf ? Seitenbild.ausPdf(datei, nr) : Seitenbild.ausBild(datei, nr));
        } catch (Exception | StackOverflowError e) {
            // Eine beschädigte Seite hält die übrigen nicht auf.
            return Erkennung.UNLESBAR;
        }
    }

    /**
     * Zeichnet eine Seite zum Ansehen.
     *
     * @param nr so, wie {@link #lies} die Seiten gezählt hat
     * @param drehung in Grad im Uhrzeigersinn
     * @return JPEG, {@code null}, wenn sie sich nicht zeichnen lässt
     */
    byte @Nullable [] zeige(Path datei, String name, int nr, int drehung) {
        Metadata angaben = new Metadata();
        angaben.set(TikaCoreProperties.RESOURCE_NAME_KEY, name);
        try (TikaInputStream inhalt = TikaInputStream.get(datei, angaben)) {
            return istPdf(inhalt, angaben)
                    ? Seitenbild.zeigePdf(datei, nr, drehung)
                    : Seitenbild.zeigeBild(datei, nr, drehung);
        } catch (Exception | StackOverflowError e) {
            return null;
        }
    }

    private static byte @Nullable [] vorschau(Path datei) {
        try {
            return Seitenbild.vorschau(datei);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private boolean istPdf(TikaInputStream inhalt, Metadata angaben) throws IOException {
        return formate.isInstanceOf(format(inhalt, angaben), PDF);
    }

    private MediaType format(TikaInputStream inhalt, Metadata angaben) throws IOException {
        return parser.getDetector().detect(inhalt, angaben, new ParseContext()).getBaseType();
    }

    private static void nimmBilder(int anzahl, Textsammler sammler) {
        try {
            for (int i = 0; i < anzahl; i++) {
                sammler.nimm("", null);
            }
        } catch (Textsammler.GrenzeErreicht e) {
            // Was bis hierher gezählt ist, bleibt.
        }
    }

    private boolean lesbar(MediaType format) {
        for (MediaType art = format; art != null; art = formate.getSupertype(art)) {
            if (lesbare.contains(art)) {
                return true;
            }
        }
        return false;
    }

    private static boolean geschuetzt(Throwable fehler) {
        for (Throwable ursache = fehler; ursache != null; ursache = ursache.getCause()) {
            if (ursache instanceof InvalidPasswordException
                    || ursache instanceof EncryptedDocumentException
                    || ursache instanceof org.apache.tika.exception.EncryptedDocumentException) {
                return true;
            }
        }
        return false;
    }
}
