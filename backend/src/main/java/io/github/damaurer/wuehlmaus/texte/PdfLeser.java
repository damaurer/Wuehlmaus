package io.github.damaurer.wuehlmaus.texte;

import io.github.damaurer.wuehlmaus.texte.Lesung.Gewinnung;
import io.github.damaurer.wuehlmaus.texte.Seitenurteil.Bildinhalt;
import io.github.damaurer.wuehlmaus.texte.Textsammler.Rohwort;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.contentstream.PDFGraphicsStreamEngine;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.io.MemoryUsageSetting;
import org.apache.pdfbox.io.RandomAccessStreamCache.StreamCacheCreateFunction;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.apache.pdfbox.util.Matrix;
import org.apache.pdfbox.util.Vector;
import org.jspecify.annotations.Nullable;

/** Liest PDF-Dateien Seite für Seite und beurteilt dabei jede einzeln. */
final class PdfLeser {

    private static final int VORSCHAU_PIXEL = 800;
    private static final long IM_SPEICHER_HOECHSTENS = 100L * 1024 * 1024;

    private PdfLeser() {}

    /**
     * @param rechnung fehlt, wenn keine Rechnungsdaten darin stecken
     * @param vorschau fehlt, wenn sich die erste Seite nicht zeichnen lässt
     */
    record Ergebnis(@Nullable ERechnung rechnung, byte @Nullable [] vorschau) {}

    static Ergebnis lies(Path datei, Textsammler sammler) throws IOException {
        try (PDDocument pdf = Loader.loadPDF(datei.toFile(), speicher())) {
            if (pdf.getNumberOfPages() == 0) {
                throw new IOException("Keine Seiten");
            }
            uebernimmFormularfelder(pdf);
            Optional<Rechnungsinhalt> rechnung = ERechnungLeser.lies(pdf);
            byte[] vorschau = zeichneErsteSeite(pdf);
            try {
                for (int nr = 1; nr <= pdf.getNumberOfPages(); nr++) {
                    liesSeite(pdf, nr, sammler);
                }
            } catch (Textsammler.GrenzeErreicht e) {
                // Was bis hierher gelesen ist, bleibt.
            }
            return new Ergebnis(
                    rechnung.map(inhalt -> ERechnungLeser.haengeAn(inhalt, sammler))
                            .orElse(null),
                    vorschau);
        }
    }

    static StreamCacheCreateFunction speicher() {
        return MemoryUsageSetting.setupMixed(IM_SPEICHER_HOECHSTENS).streamCache;
    }

    /** Ausgefüllte Felder liegen sonst neben dem Seiteninhalt und fehlen im Text. */
    static void uebernimmFormularfelder(PDDocument pdf) {
        try {
            PDAcroForm formular = pdf.getDocumentCatalog().getAcroForm();
            if (formular != null) {
                formular.flatten();
            }
        } catch (IOException | RuntimeException e) {
            // Dann fehlen höchstens die Einträge, der übrige Text ist da.
        }
    }

    /** Jedes Wort einer Seite mit seiner Lage. */
    static List<Rohwort> woerter(PDDocument pdf, int nr) throws IOException {
        Seitenleser leser = new Seitenleser(pdf.getPage(nr - 1));
        leser.setStartPage(nr);
        leser.setEndPage(nr);
        leser.getText(pdf);
        return leser.woerter;
    }

    private static void liesSeite(PDDocument pdf, int nr, Textsammler sammler) {
        String text = "";
        boolean brauchbar;
        Seitenleser leser = null;
        try {
            leser = new Seitenleser(pdf.getPage(nr - 1));
            leser.setStartPage(nr);
            leser.setEndPage(nr);
            text = leser.getText(pdf);
            brauchbar = Seitenurteil.brauchbar(
                    text, leser.zeichen, leser.unlesbar, () -> new Bildfinder(pdf.getPage(nr - 1)).suche());
        } catch (IOException | RuntimeException e) {
            // Eine beschädigte Seite hält die übrigen nicht auf.
            brauchbar = false;
        }
        if (brauchbar) {
            Gewinnung gewinnung = leser.unsichtbar * 2 > leser.zeichen ? Gewinnung.TEXTEBENE_SCAN : Gewinnung.TEXTEBENE;
            sammler.nimm(text, gewinnung, leser.woerter);
        } else {
            sammler.nimm("", null);
        }
    }

    private static byte @Nullable [] zeichneErsteSeite(PDDocument pdf) {
        try {
            PDRectangle groesse = pdf.getPage(0).getCropBox();
            PDFRenderer zeichner = new PDFRenderer(pdf);
            zeichner.setSubsamplingAllowed(true);
            BufferedImage bild = zeichner.renderImage(
                    0, VORSCHAU_PIXEL / Math.max(groesse.getWidth(), groesse.getHeight()), ImageType.RGB);
            var jpeg = new ByteArrayOutputStream();
            return ImageIO.write(bild, "jpeg", jpeg) ? jpeg.toByteArray() : null;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /**
     * Merkt sich zu jedem Wort, wo es steht, und zählt, wie viele Zeichen sich keinem Buchstaben zuordnen
     * lassen.
     */
    private static final class Seitenleser extends PDFTextStripper {

        /** So weit reicht Schrift über und unter ihre Grundlinie, gemessen an der Schriftgröße. */
        private static final double OBERLAENGE = 0.8;

        private static final double UNTERLAENGE = 0.22;

        private final PDRectangle groesse;
        private final int viertel;
        private final List<Rohwort> woerter = new ArrayList<>();
        private int zeichen;
        private int unlesbar;
        /** Programme zur Texterkennung legen ihren Text so über das Bild der Seite. */
        private int unsichtbar;

        Seitenleser(PDPage seite) {
            groesse = seite.getCropBox();
            viertel = Math.floorMod(seite.getRotation() / 90, 4);
        }

        /** Bekommt meistens ein Wort, aber eine ganze Zeile, wenn die Leerzeichen darin Schriftzeichen sind. */
        @Override
        protected void writeString(String text, List<TextPosition> stellen) throws IOException {
            super.writeString(text, stellen);
            StringBuilder wort = new StringBuilder();
            Rectangle2D lage = null;
            for (TextPosition stelle : stellen) {
                String buchstabe = stelle.getUnicode();
                if (buchstabe == null || buchstabe.isBlank()) {
                    merke(wort, lage);
                    lage = null;
                    continue;
                }
                wort.append(buchstabe);
                Rectangle2D dazu = lage(stelle);
                lage = lage == null ? dazu : lage.createUnion(dazu);
            }
            merke(wort, lage);
        }

        private void merke(StringBuilder wort, @Nullable Rectangle2D lage) {
            if (lage != null) {
                woerter.add(new Rohwort(wort.toString(), new int[] {
                    anteil(lage.getMinX()), anteil(lage.getMinY()), anteil(lage.getMaxX()), anteil(lage.getMaxY())
                }));
            }
            wort.setLength(0);
        }

        private static int anteil(double wert) {
            return (int) Math.round(Math.clamp(wert, 0, 1) * 10_000);
        }

        /** In Anteilen der Seite, so wie ein Betrachter sie zeigt, also auch bei gedrehten Seiten und Zeilen. */
        private Rectangle2D lage(TextPosition stelle) {
            Matrix schrift = stelle.getTextMatrix();
            double x = schrift.getTranslateX();
            double y = schrift.getTranslateY();
            double nachObenX = schrift.getShearX();
            double nachObenY = schrift.getScaleY();
            Rectangle2D ergebnis = null;
            for (double hoehe : new double[] {-UNTERLAENGE, OBERLAENGE}) {
                for (double[] ecke : new double[][] {{x, y}, {stelle.getEndX(), stelle.getEndY()}}) {
                    Point2D punkt = aufSeite(ecke[0] + hoehe * nachObenX, ecke[1] + hoehe * nachObenY);
                    if (ergebnis == null) {
                        ergebnis = new Rectangle2D.Double(punkt.getX(), punkt.getY(), 0, 0);
                    } else {
                        ergebnis.add(punkt);
                    }
                }
            }
            return ergebnis;
        }

        /** PDF zählt von links unten und dreht die Seite erst beim Anzeigen. */
        private Point2D aufSeite(double x, double y) {
            double rechts = x / groesse.getWidth();
            double hoch = y / groesse.getHeight();
            return switch (viertel) {
                case 1 -> new Point2D.Double(hoch, rechts);
                case 2 -> new Point2D.Double(1 - rechts, hoch);
                case 3 -> new Point2D.Double(1 - hoch, 1 - rechts);
                default -> new Point2D.Double(rechts, 1 - hoch);
            };
        }

        @Override
        protected void showGlyph(Matrix lage, PDFont schrift, int code, Vector vorschub) throws IOException {
            zeichen++;
            if (getGraphicsState().getTextState().getRenderingMode() == RenderingMode.NEITHER) {
                unsichtbar++;
            }
            String buchstabe = schrift.toUnicode(code);
            if (buchstabe == null || buchstabe.codePoints().anyMatch(Seitenleser::ohneBedeutung)) {
                unlesbar++;
            }
            super.showGlyph(lage, schrift, code, vorschub);
        }

        private static boolean ohneBedeutung(int z) {
            return z == 0xFFFD
                    || Character.getType(z) == Character.PRIVATE_USE
                    || z < ' ' && !Character.isWhitespace(z);
        }
    }

    /** Sieht nach, was außer Text auf einer Seite ist, ohne es zu zeichnen. */
    private static final class Bildfinder extends PDFGraphicsStreamEngine {

        private double bildflaeche;
        private boolean leer = true;

        Bildfinder(PDPage seite) {
            super(seite);
        }

        Bildinhalt suche() throws IOException {
            processPage(getPage());
            PDRectangle groesse = getPage().getCropBox();
            return new Bildinhalt(Math.min(1, bildflaeche / (groesse.getWidth() * groesse.getHeight())), leer);
        }

        @Override
        public void drawImage(PDImage bild) {
            // Ein Bild füllt immer das Einheitsquadrat, seine Größe steckt in der Matrix.
            bildflaeche += Math.abs(getGraphicsState()
                    .getCurrentTransformationMatrix()
                    .createAffineTransform()
                    .getDeterminant());
            leer = false;
        }

        @Override
        public void strokePath() {
            leer = false;
        }

        @Override
        public void fillPath(int regel) {
            leer = false;
        }

        @Override
        public void fillAndStrokePath(int regel) {
            leer = false;
        }

        @Override
        public void shadingFill(COSName verlauf) {
            leer = false;
        }

        @Override
        public void appendRectangle(Point2D a, Point2D b, Point2D c, Point2D d) {}

        @Override
        public void clip(int regel) {}

        @Override
        public void moveTo(float x, float y) {}

        @Override
        public void lineTo(float x, float y) {}

        @Override
        public void curveTo(float x1, float y1, float x2, float y2, float x3, float y3) {}

        @Override
        public Point2D getCurrentPoint() {
            return new Point2D.Float();
        }

        @Override
        public void closePath() {}

        @Override
        public void endPath() {}
    }
}
