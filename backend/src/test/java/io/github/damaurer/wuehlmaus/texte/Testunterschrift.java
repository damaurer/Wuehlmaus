package io.github.damaurer.wuehlmaus.texte;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.contentstream.PDFStreamEngine;
import org.apache.pdfbox.contentstream.operator.DrawObject;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.contentstream.operator.state.Concatenate;
import org.apache.pdfbox.contentstream.operator.state.Restore;
import org.apache.pdfbox.contentstream.operator.state.Save;
import org.apache.pdfbox.contentstream.operator.state.SetMatrix;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.util.Matrix;

/** Ein erfundener Schriftzug, für Tests aller Module. */
public final class Testunterschrift {

    private static final int SCHRIFT = new Color(20, 40, 110).getRGB();

    private Testunterschrift() {}

    /** Rund um die Schrift bleibt ein Zehntel frei. */
    public static byte[] png(int breite, int hoehe) throws IOException {
        BufferedImage bild = new BufferedImage(breite, hoehe, BufferedImage.TYPE_INT_ARGB);
        Graphics2D stift = bild.createGraphics();
        stift.setColor(new Color(SCHRIFT));
        stift.setStroke(new BasicStroke(hoehe / 40f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        Path2D zug = new Path2D.Double();
        zug.moveTo(breite * 0.1, hoehe * 0.8);
        for (int i = 0; i < 6; i++) {
            zug.quadTo(
                    breite * (0.16 + 0.13 * i),
                    hoehe * (i % 2 == 0 ? 0.0 : 0.3),
                    breite * (0.2 + 0.13 * i),
                    hoehe * 0.8);
        }
        stift.draw(zug);
        stift.dispose();
        return png(bild);
    }

    static byte[] png(BufferedImage bild) throws IOException {
        var ausgabe = new ByteArrayOutputStream();
        ImageIO.write(bild, "png", ausgabe);
        return ausgabe.toByteArray();
    }

    /** Wo in einem PDF Bilder mit durchsichtigem Grund stehen, seitenweise von oben nach unten. */
    public static List<PDRectangle> in(byte[] datei) throws IOException {
        List<PDRectangle> stellen = new ArrayList<>();
        try (PDDocument pdf = Loader.loadPDF(datei)) {
            for (PDPage seite : pdf.getPages()) {
                new Bildsuche(stellen).processPage(seite);
            }
        }
        return stellen;
    }

    private static final class Bildsuche extends PDFStreamEngine {

        private final List<PDRectangle> stellen;

        Bildsuche(List<PDRectangle> stellen) {
            this.stellen = stellen;
            addOperator(new Concatenate(this));
            addOperator(new DrawObject(this));
            addOperator(new SetMatrix(this));
            addOperator(new Save(this));
            addOperator(new Restore(this));
        }

        @Override
        protected void processOperator(Operator befehl, List<COSBase> angaben) throws IOException {
            if (befehl.getName().equals("Do")
                    && getResources().getXObject((COSName) angaben.getFirst()) instanceof PDImageXObject bild
                    && bild.getSoftMask() != null) {
                Matrix lage = getGraphicsState().getCurrentTransformationMatrix();
                stellen.add(new PDRectangle(
                        lage.getTranslateX(),
                        lage.getTranslateY(),
                        lage.getScalingFactorX(),
                        lage.getScalingFactorY()));
            } else {
                super.processOperator(befehl, angaben);
            }
        }
    }
}
