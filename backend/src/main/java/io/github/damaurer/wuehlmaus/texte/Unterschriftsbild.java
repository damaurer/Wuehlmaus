package io.github.damaurer.wuehlmaus.texte;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.Optional;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.jspecify.annotations.Nullable;

/** Eine Unterschrift als PNG mit durchsichtigem Grund. */
public final class Unterschriftsbild {

    public static final int BYTES_HOECHSTENS = 500_000;

    private static final long PUNKTE_HOECHSTENS = 6_000_000;

    /** So groß genügt es auch für ein breites Feld in Druckqualität. */
    private static final int BREITE_HOECHSTENS = 1_200;

    private static final int HOEHE_HOECHSTENS = 600;

    private static final int BREITE_MINDESTENS = 20;

    private static final int HOEHE_MINDESTENS = 5;

    /** Darunter ist ein Punkt kaum zu sehen, von 255. */
    private static final int SICHTBAR = 24;

    /** Bedeckt es mehr, ist der Grund nicht durchsichtig und verdeckte, was auf dem Blatt steht. */
    private static final double BEDECKT_HOECHSTENS = 0.6;

    /** Schmale Felder sind meistens nur die Linie. Geschrieben ist darüber hinaus. In Punkt, 72 sind ein Zoll. */
    private static final float FELDHOEHE_MINDESTENS = 34;

    private static final float FELDHOEHE_HOECHSTENS = 90;

    private Unterschriftsbild() {}

    /**
     * Schneidet den Rand weg und verkleinert, was zu groß ist. Außer dem Bild selbst bleibt aus der Datei nichts übrig.
     *
     * @return leer, wenn es kein solches Bild ist
     */
    public static Optional<byte[]> bereite(byte[] png) {
        if (png.length > BYTES_HOECHSTENS) {
            return Optional.empty();
        }
        try {
            BufferedImage bild = lies(png);
            return bild == null ? Optional.empty() : zugeschnitten(bild);
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
    }

    private static @Nullable BufferedImage lies(byte[] png) throws IOException {
        Iterator<ImageReader> leser = ImageIO.getImageReadersByFormatName("png");
        ImageReader einer = leser.next();
        try (ImageInputStream quelle = ImageIO.createImageInputStream(new ByteArrayInputStream(png))) {
            einer.setInput(quelle, true, true);
            // Ein kleines PNG kann ausgepackt riesig sein.
            return (long) einer.getWidth(0) * einer.getHeight(0) > PUNKTE_HOECHSTENS ? null : einer.read(0);
        } finally {
            einer.dispose();
        }
    }

    private static Optional<byte[]> zugeschnitten(BufferedImage bild) throws IOException {
        int links = bild.getWidth();
        int oben = bild.getHeight();
        int rechts = -1;
        int unten = -1;
        long bedeckt = 0;
        for (int y = 0; y < bild.getHeight(); y++) {
            for (int x = 0; x < bild.getWidth(); x++) {
                if (bild.getRGB(x, y) >>> 24 >= SICHTBAR) {
                    links = Math.min(links, x);
                    rechts = Math.max(rechts, x);
                    oben = Math.min(oben, y);
                    unten = Math.max(unten, y);
                    bedeckt++;
                }
            }
        }
        int breite = rechts - links + 1;
        int hoehe = unten - oben + 1;
        if (breite < BREITE_MINDESTENS || hoehe < HOEHE_MINDESTENS || bedeckt > BEDECKT_HOECHSTENS * breite * hoehe) {
            return Optional.empty();
        }
        double massstab = Math.min(1, Math.min((double) BREITE_HOECHSTENS / breite, (double) HOEHE_HOECHSTENS / hoehe));
        BufferedImage fertig = new BufferedImage(
                Math.max(1, (int) Math.round(breite * massstab)),
                Math.max(1, (int) Math.round(hoehe * massstab)),
                BufferedImage.TYPE_INT_ARGB);
        Graphics2D stift = fertig.createGraphics();
        stift.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        stift.drawImage(bild, 0, 0, fertig.getWidth(), fertig.getHeight(), links, oben, rechts + 1, unten + 1, null);
        stift.dispose();
        var ausgabe = new ByteArrayOutputStream();
        ImageIO.write(fertig, "png", ausgabe);
        return Optional.of(ausgabe.toByteArray());
    }

    /** Unten links im Feld, unverzerrt. In einem schmalen Feld ragt sie nach oben hinaus. */
    static void zeichne(PDDocument pdf, PDPageContentStream stift, PDRectangle feld, byte[] png) throws IOException {
        var bild = LosslessFactory.createFromImage(pdf, ImageIO.read(new ByteArrayInputStream(png)));
        float hoehe = Math.clamp(feld.getHeight(), FELDHOEHE_MINDESTENS, FELDHOEHE_HOECHSTENS);
        float massstab = Math.min(feld.getWidth() / bild.getWidth(), hoehe / bild.getHeight());
        stift.drawImage(
                bild,
                feld.getLowerLeftX(),
                feld.getLowerLeftY(),
                bild.getWidth() * massstab,
                bild.getHeight() * massstab);
    }
}
