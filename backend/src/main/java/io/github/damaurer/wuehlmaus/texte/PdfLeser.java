package io.github.damaurer.wuehlmaus.texte;

import io.github.damaurer.wuehlmaus.texte.Lesung.Gewinnung;
import io.github.damaurer.wuehlmaus.texte.Seitenurteil.Bildinhalt;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Path;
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
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.util.Matrix;
import org.apache.pdfbox.util.Vector;
import org.jspecify.annotations.Nullable;

/** Liest PDF-Dateien Seite für Seite und beurteilt dabei jede einzeln. */
final class PdfLeser {

    private static final int VORSCHAU_PIXEL = 800;
    private static final long IM_SPEICHER_HOECHSTENS = 100L * 1024 * 1024;

    private PdfLeser() {}

    /** @return das Vorschaubild, wenn es sich zeichnen lässt */
    static byte @Nullable [] lies(Path datei, Textsammler sammler) throws IOException {
        try (PDDocument pdf = Loader.loadPDF(datei.toFile(), speicher())) {
            if (pdf.getNumberOfPages() == 0) {
                throw new IOException("Keine Seiten");
            }
            uebernimmFormularfelder(pdf);
            byte[] vorschau = zeichneErsteSeite(pdf);
            try {
                for (int nr = 1; nr <= pdf.getNumberOfPages(); nr++) {
                    liesSeite(pdf, nr, sammler);
                }
            } catch (Textsammler.GrenzeErreicht e) {
                // Was bis hierher gelesen ist, bleibt.
            }
            return vorschau;
        }
    }

    static StreamCacheCreateFunction speicher() {
        return MemoryUsageSetting.setupMixed(IM_SPEICHER_HOECHSTENS).streamCache;
    }

    /** Ausgefüllte Felder liegen sonst neben dem Seiteninhalt und fehlen im Text. */
    private static void uebernimmFormularfelder(PDDocument pdf) {
        try {
            PDAcroForm formular = pdf.getDocumentCatalog().getAcroForm();
            if (formular != null) {
                formular.flatten();
            }
        } catch (IOException | RuntimeException e) {
            // Dann fehlen höchstens die Einträge, der übrige Text ist da.
        }
    }

    private static void liesSeite(PDDocument pdf, int nr, Textsammler sammler) {
        String text = "";
        boolean brauchbar;
        try {
            Seitenleser leser = new Seitenleser();
            leser.setStartPage(nr);
            leser.setEndPage(nr);
            text = leser.getText(pdf);
            brauchbar = Seitenurteil.brauchbar(
                    text, leser.zeichen, leser.unlesbar, () -> new Bildfinder(pdf.getPage(nr - 1)).suche());
        } catch (IOException | RuntimeException e) {
            // Eine beschädigte Seite hält die übrigen nicht auf.
            brauchbar = false;
        }
        sammler.nimm(text, brauchbar ? Gewinnung.TEXTEBENE : null);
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

    /** Zählt mit, wie viele Zeichen sich keinem Buchstaben zuordnen lassen. */
    private static final class Seitenleser extends PDFTextStripper {

        private int zeichen;
        private int unlesbar;

        @Override
        protected void showGlyph(Matrix lage, PDFont schrift, int code, Vector vorschub) throws IOException {
            zeichen++;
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
