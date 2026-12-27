package io.github.damaurer.wuehlmaus.testsatz;

import java.awt.image.BufferedImage;
import java.awt.image.ConvolveOp;
import java.awt.image.DataBufferByte;
import java.awt.image.Kernel;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.Random;
import java.util.stream.IntStream;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;

/**
 * Macht aus einem gesetzten Dokument einen Scan oder ein Handyfoto. Der Zufall hängt nur vom Namen des
 * Dokuments ab, deshalb entsteht jedes Mal dasselbe Bild.
 */
final class Abbild {

    private static final int RAUSCHEN = 1 << 16;
    private static final int FOTO_BREITE = 2400;
    private static final int FOTO_HOEHE = 3200;

    private final Random zufall;
    private final float[] rauschen = new float[RAUSCHEN];

    private Abbild(String name) {
        zufall = new Random(name.hashCode());
        for (int i = 0; i < RAUSCHEN; i++) {
            rauschen[i] = (float) zufall.nextGaussian();
        }
    }

    static byte[] erzeuge(String name, Testdokument.Wiedergabe wiedergabe, byte[] pdf) throws IOException {
        Abbild abbild = new Abbild(name);
        try (PDDocument vorlage = Loader.loadPDF(pdf)) {
            return switch (wiedergabe) {
                case TEXT -> throw new IllegalArgumentException("Hat kein Abbild");
                case SCAN, SCAN_SCHLECHT -> abbild.scan(vorlage, name, wiedergabe);
                case FOTO -> abbild.foto(vorlage);
            };
        }
    }

    private byte[] scan(PDDocument vorlage, String name, Testdokument.Wiedergabe wiedergabe) throws IOException {
        boolean schlecht = wiedergabe == Testdokument.Wiedergabe.SCAN_SCHLECHT;
        int dpi = schlecht ? 150 : 300;
        try (PDDocument ziel = new PDDocument()) {
            ziel.setDocumentId((long) name.hashCode());
            PDFRenderer zeichner = new PDFRenderer(vorlage);
            for (int i = 0; i < vorlage.getNumberOfPages(); i++) {
                BufferedImage seite = zeichner.renderImageWithDPI(i, dpi, ImageType.GRAY);
                byte[] jpeg = schlecht ? jpeg(schlechterScan(seite), 0.35f) : jpeg(saubererScan(seite), 0.75f);
                var bild = JPEGFactory.createFromStream(ziel, new ByteArrayInputStream(jpeg));
                PDPage blatt = new PDPage(new PDRectangle(bild.getWidth() * 72f / dpi, bild.getHeight() * 72f / dpi));
                ziel.addPage(blatt);
                try (PDPageContentStream inhalt = new PDPageContentStream(ziel, blatt)) {
                    inhalt.drawImage(
                            bild,
                            0,
                            0,
                            blatt.getMediaBox().getWidth(),
                            blatt.getMediaBox().getHeight());
                }
            }
            ByteArrayOutputStream inhalt = new ByteArrayOutputStream();
            ziel.save(inhalt);
            return inhalt.toByteArray();
        }
    }

    private BufferedImage saubererScan(BufferedImage seite) {
        int b = seite.getWidth();
        int h = seite.getHeight();
        double[] ecken = gedreht(b, h, (zufall.nextDouble() - 0.5) * 0.8);
        return bilde(seite, b, h, ecken, false, (x, y, grau) -> 20 + grau * 0.9f, 2);
    }

    /** Schief, blass, mit dunklem Rand, Flecken und einem Streifen. Etwa jede dritte Seite liegt falsch herum. */
    private BufferedImage schlechterScan(BufferedImage seite) {
        int b = seite.getWidth();
        int h = seite.getHeight();
        double winkel = (1.2 + zufall.nextDouble() * 1.5) * (zufall.nextBoolean() ? 1 : -1);
        float schatten = 0.03f + zufall.nextFloat() * 0.05f;
        int streifen = b / 5 + zufall.nextInt(b / 2);
        BufferedImage bild = bilde(
                weich(seite, 1),
                b,
                h,
                gedreht(b, h, winkel),
                false,
                (x, y, grau) -> {
                    float rand = Math.max(0, 1 - x / (schatten * b));
                    return (72 + grau * 0.58f) * (1 - 0.55f * rand) - (Math.abs(x - streifen) < 2 ? 28 : 0);
                },
                9);
        byte[] punkte = punkte(bild);
        for (int fleck = 0; fleck < b * h / 10_000; fleck++) {
            int groesse = 1 + zufall.nextInt(3);
            int links = zufall.nextInt(b - groesse);
            int oben = zufall.nextInt(h - groesse);
            for (int i = 0; i < groesse * groesse; i++) {
                punkte[(oben + i / groesse) * b + links + i % groesse] = 70;
            }
        }
        return switch (zufall.nextInt(6)) {
            case 0 -> gewendet(bild, 1);
            case 1 -> gewendet(bild, 2);
            default -> bild;
        };
    }

    /** Ein Blatt auf einem Holztisch, schräg von oben, mit Schatten und Licht von einer Seite. */
    private byte[] foto(PDDocument vorlage) throws IOException {
        if (vorlage.getNumberOfPages() != 1) {
            throw new IllegalArgumentException("Ein Foto zeigt nur eine Seite");
        }
        BufferedImage seite = weich(new PDFRenderer(vorlage).renderImageWithDPI(0, 220, ImageType.GRAY), 1);
        double masstab = Math.min(FOTO_BREITE * 0.88 / seite.getWidth(), FOTO_HOEHE * 0.9 / seite.getHeight());
        double b = seite.getWidth() * masstab;
        double h = seite.getHeight() * masstab;
        double[] ecken = gedreht(b, h, (zufall.nextDouble() - 0.5) * 7);
        for (int i = 0; i < 8; i++) {
            ecken[i] += (i % 2 == 0 ? (FOTO_BREITE - b) / 2 : (FOTO_HOEHE - h) / 2)
                    + (zufall.nextDouble() - 0.5) * FOTO_BREITE * 0.045;
        }
        boolean lichtLinks = zufall.nextBoolean();
        double schattenlage = 0.35 + zufall.nextDouble() * 0.5;
        BufferedImage bild = bilde(
                seite,
                FOTO_BREITE,
                FOTO_HOEHE,
                ecken,
                true,
                (x, y, grau) -> {
                    double seitlich = (double) x / FOTO_BREITE;
                    double licht = 0.62 + 0.36 * (lichtLinks ? 1 - seitlich : seitlich) - 0.08 * y / FOTO_HOEHE;
                    double kante = (seitlich + (double) y / FOTO_HOEHE) / 2 - schattenlage;
                    double schatten = 1 - 0.28 / (1 + Math.exp(-kante * 40));
                    return (float) ((26 + grau * 0.88) * licht * schatten);
                },
                5);
        if (zufall.nextInt(3) > 0) {
            return jpeg(bild, 0.8f);
        }
        return mitAusrichtung(jpeg(gewendet(bild, 3), 0.8f));
    }

    @FunctionalInterface
    private interface Licht {
        float wert(int x, int y, float grau);
    }

    /**
     * Legt die Seite mit ihren vier Ecken in ein neues Bild.
     *
     * @param ecken x und y je Ecke, links oben beginnend im Uhrzeigersinn
     * @param tisch färbt das Bild und legt Holz neben das Blatt, sonst ist es daneben dunkelgrau
     */
    private BufferedImage bilde(
            BufferedImage seite, int breite, int hoehe, double[] ecken, boolean tisch, Licht licht, float staerke) {
        int b = seite.getWidth();
        int h = seite.getHeight();
        byte[] quelle = punkte(seite);
        double[] m = abbildung(ecken, new double[] {0, 0, b, 0, b, h, 0, h});
        BufferedImage bild =
                new BufferedImage(breite, hoehe, tisch ? BufferedImage.TYPE_3BYTE_BGR : BufferedImage.TYPE_BYTE_GRAY);
        byte[] ziel = punkte(bild);
        int versatz = zufall.nextInt(RAUSCHEN);
        IntStream.range(0, hoehe).parallel().forEach(y -> {
            for (int x = 0; x < breite; x++) {
                double teiler = m[6] * x + m[7] * y + 1;
                double u = (m[0] * x + m[1] * y + m[2]) / teiler;
                double v = (m[3] * x + m[4] * y + m[5]) / teiler;
                boolean blatt = u >= 0 && v >= 0 && u < b - 1 && v < h - 1;
                float grau = blatt
                        ? zwischenwert(quelle, b, u, v)
                        : tisch ? 105 + 22 * (float) Math.sin(x * 0.021 + 2.5 * Math.sin(y * 0.0017)) : 150;
                // Teilerfremd zur Breite, sonst wiederholt sich das Rauschen als Muster.
                float wert =
                        licht.wert(x, y, grau) + staerke * rauschen[(versatz + x * 7 + y * 40_503) & (RAUSCHEN - 1)];
                int stelle = y * breite + x;
                if (tisch) {
                    ziel[stelle * 3] = stufe(wert * (blatt ? 0.86f : 0.45f));
                    ziel[stelle * 3 + 1] = stufe(wert * (blatt ? 0.96f : 0.72f));
                    ziel[stelle * 3 + 2] = stufe(wert * (blatt ? 1 : 1.05f));
                } else {
                    ziel[stelle] = stufe(wert);
                }
            }
        });
        return bild;
    }

    private static float zwischenwert(byte[] quelle, int breite, double u, double v) {
        int x = (int) u;
        int y = (int) v;
        float rechts = (float) (u - x);
        float unten = (float) (v - y);
        int i = y * breite + x;
        float oben = (quelle[i] & 255) * (1 - rechts) + (quelle[i + 1] & 255) * rechts;
        float darunter = (quelle[i + breite] & 255) * (1 - rechts) + (quelle[i + breite + 1] & 255) * rechts;
        return oben * (1 - unten) + darunter * unten;
    }

    private static byte stufe(float wert) {
        return (byte) Math.clamp(Math.round(wert), 0, 255);
    }

    /** Die Ecken eines Blatts, das um seine Mitte gedreht ist. */
    private static double[] gedreht(double breite, double hoehe, double grad) {
        double cos = Math.cos(Math.toRadians(grad));
        double sin = Math.sin(Math.toRadians(grad));
        double[] ecken = {0, 0, breite, 0, breite, hoehe, 0, hoehe};
        for (int i = 0; i < 8; i += 2) {
            double x = ecken[i] - breite / 2;
            double y = ecken[i + 1] - hoehe / 2;
            ecken[i] = x * cos - y * sin + breite / 2;
            ecken[i + 1] = x * sin + y * cos + hoehe / 2;
        }
        return ecken;
    }

    /** Die perspektivische Abbildung, die vier Punkte auf vier andere legt, als acht Zahlen. */
    private static double[] abbildung(double[] von, double[] nach) {
        double[][] g = new double[8][];
        for (int i = 0; i < 4; i++) {
            double x = von[2 * i];
            double y = von[2 * i + 1];
            double u = nach[2 * i];
            double v = nach[2 * i + 1];
            g[2 * i] = new double[] {x, y, 1, 0, 0, 0, -u * x, -u * y, u};
            g[2 * i + 1] = new double[] {0, 0, 0, x, y, 1, -v * x, -v * y, v};
        }
        for (int s = 0; s < 8; s++) {
            int beste = s;
            for (int z = s + 1; z < 8; z++) {
                if (Math.abs(g[z][s]) > Math.abs(g[beste][s])) {
                    beste = z;
                }
            }
            double[] zeile = g[beste];
            g[beste] = g[s];
            g[s] = zeile;
            for (int z = 0; z < 8; z++) {
                if (z != s) {
                    double faktor = g[z][s] / zeile[s];
                    for (int k = s; k < 9; k++) {
                        g[z][k] -= faktor * zeile[k];
                    }
                }
            }
        }
        double[] loesung = new double[8];
        for (int i = 0; i < 8; i++) {
            loesung[i] = g[i][8] / g[i][i];
        }
        return loesung;
    }

    private static BufferedImage weich(BufferedImage bild, int radius) {
        int seite = 2 * radius + 1;
        float[] anteile = new float[seite * seite];
        Arrays.fill(anteile, 1f / anteile.length);
        BufferedImage ziel = new BufferedImage(bild.getWidth(), bild.getHeight(), bild.getType());
        return new ConvolveOp(new Kernel(seite, seite, anteile), ConvolveOp.EDGE_NO_OP, null).filter(bild, ziel);
    }

    /** Dreht um ein Vielfaches von 90 Grad im Uhrzeigersinn. */
    private static BufferedImage gewendet(BufferedImage bild, int viertel) {
        int b = bild.getWidth();
        int h = bild.getHeight();
        BufferedImage ziel = new BufferedImage(viertel == 2 ? b : h, viertel == 2 ? h : b, bild.getType());
        byte[] von = punkte(bild);
        byte[] nach = punkte(ziel);
        int kanaele = von.length / (b * h);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < b; x++) {
                int stelle = switch (viertel) {
                    case 1 -> x * h + h - 1 - y;
                    case 2 -> (h - 1 - y) * b + b - 1 - x;
                    default -> (b - 1 - x) * h + y;
                };
                System.arraycopy(von, (y * b + x) * kanaele, nach, stelle * kanaele, kanaele);
            }
        }
        return ziel;
    }

    private static byte[] punkte(BufferedImage bild) {
        return ((DataBufferByte) bild.getRaster().getDataBuffer()).getData();
    }

    private static byte[] jpeg(BufferedImage bild, float guete) throws IOException {
        ImageWriter schreiber = ImageIO.getImageWritersByFormatName("jpeg").next();
        ImageWriteParam angaben = schreiber.getDefaultWriteParam();
        angaben.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
        angaben.setCompressionQuality(guete);
        ByteArrayOutputStream ziel = new ByteArrayOutputStream();
        try (var ausgabe = ImageIO.createImageOutputStream(ziel)) {
            schreiber.setOutput(ausgabe);
            schreiber.write(null, new IIOImage(bild, null, null), angaben);
        } finally {
            schreiber.dispose();
        }
        return ziel.toByteArray();
    }

    /** Ergänzt die EXIF-Angabe, mit der Handys sagen, dass das Bild im Uhrzeigersinn zu drehen ist. */
    private static byte[] mitAusrichtung(byte[] jpeg) {
        byte[] exif = {
            (byte) 0xFF,
            (byte) 0xE1,
            0,
            34,
            'E',
            'x',
            'i',
            'f',
            0,
            0, // Kopf und Länge
            'M',
            'M',
            0,
            42,
            0,
            0,
            0,
            8, // TIFF, höchstes Byte zuerst
            0,
            1,
            0x01,
            0x12,
            0,
            3,
            0,
            0,
            0,
            1,
            0,
            6,
            0,
            0, // ein Eintrag: Ausrichtung 6
            0,
            0,
            0,
            0 // keine weiteren Angaben
        };
        byte[] ergebnis = new byte[jpeg.length + exif.length];
        System.arraycopy(jpeg, 0, ergebnis, 0, 2);
        System.arraycopy(exif, 0, ergebnis, 2, exif.length);
        System.arraycopy(jpeg, 2, ergebnis, 2 + exif.length, jpeg.length - 2);
        return ergebnis;
    }
}
