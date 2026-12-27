package io.github.damaurer.wuehlmaus.texte;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import io.github.damaurer.wuehlmaus.texte.Erkennung.Wortlage;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Random;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SeitenerkennungTest {

    private static final int BREITE = 1654;
    private static final int HOEHE = 2339;
    private static final Texterkennung NICHTS = attrappe(List.of());

    private final Seitenerkennung erkennung = new Seitenerkennung(new Tesseract());

    /** Die Lage gilt immer auf der aufrechten Seite, egal wie das Blatt im Scanner lag. */
    @ParameterizedTest
    @CsvSource({"0, 0, 0", "1, 0, 270", "2, 0, 180", "3, 0, 90", "0, 4, 0", "0, -9, 0", "2, 3, 180"})
    @ExtendWith(MitProgrammen.class)
    void findetWoerterAuchAufVerdrehtenUndSchiefenSeiten(int viertel, double grad, int drehung) throws Exception {
        Graubild seite = seite(grad).gedreht(viertel);

        Erkennung erkannt = erkennung.erkenne(seite);

        assertThat(erkannt.drehung()).isEqualTo(drehung);
        assertThat(erkannt.unsicher()).isFalse();
        assertThat(erkannt.text()).contains("Zeile 7 mit erfundenem Text", "Kundennummer");
        Wortlage wort = lage(erkannt, "Kundennummer");
        double[] mitte = {1100, 1480};
        AffineTransform.getRotateInstance(Math.toRadians(grad), BREITE / 2.0, HOEHE / 2.0)
                .transform(mitte, 0, mitte, 0, 1);
        assertThat((wort.links() + wort.rechts()) / 2.0).isCloseTo(mitte[0] / BREITE * 10_000, within(100.0));
        assertThat((wort.oben() + wort.unten()) / 2.0).isCloseTo(mitte[1] / HOEHE * 10_000, within(100.0));
    }

    /** So stehen auf vielen Rechnungen der Name der Firma und die Köpfe von Tabellen. */
    @ParameterizedTest
    @CsvSource({"0, 0, 1654, 280", "130, 100, 1390, 180", "130, 150, 1390, 60"})
    @ExtendWith(MitProgrammen.class)
    void liestWeisseSchriftAufFarbigenBalken(int links, int oben, int breite, int hoehe) throws Exception {
        for (Color farbe : List.of(new Color(20, 60, 140), new Color(200, 120, 40))) {
            Graubild seite = seite(0, stift -> {
                stift.setColor(farbe);
                stift.fillRect(links, oben, breite, hoehe);
                stift.setColor(Color.WHITE);
                stift.drawString("Stadtwerke Beispielhausen", 200, 192);
            });

            assertThat(erkennung.erkenne(seite).text()).contains("Stadtwerke Beispielhausen", "Zeile 7 mit");
        }
    }

    @Test
    void eineLeereRueckseiteIstNichtUnsicher() throws IOException {
        Graubild leer = leeresBlatt();
        Random zufall = new Random(1);
        for (int i = 0; i < leer.punkte().length; i++) {
            leer.punkte()[i] = (byte) (225 + zufall.nextGaussian() * 6);
        }

        assertThat(new Seitenerkennung(NICHTS).erkenne(leer)).isEqualTo(Erkennung.LEER);
        assertThat(Erkennung.LEER.unsicher()).isFalse();
    }

    @Test
    void eineSeiteOhneLesbarenTextIstUnsicher() throws IOException {
        assertThat(new Seitenerkennung(NICHTS).erkenne(seite(0))).isEqualTo(Erkennung.UNLESBAR);
        assertThat(Erkennung.UNLESBAR.unsicher()).isTrue();
    }

    @Test
    void behaeltZeilenUndAbsaetzeUndLaesstFleckenWeg() throws IOException {
        Texterkennung feste = attrappe(List.of(
                wort("Netto", 95, 1, 1),
                wort("179,50", 90, 1, 1),
                wort("|", 20, 1, 1),
                wort("Gesamt", 95, 2, 1),
                wort("Gru\u0308\u00dfe", 95, 3, 2)));

        Erkennung erkannt = new Seitenerkennung(feste).erkenne(seite(0));

        assertThat(erkannt.text()).isEqualTo("Netto 179,50\nGesamt\n\nGrüße");
        assertThat(erkannt.woerter())
                .extracting(w -> erkannt.text().substring(w.anfang(), w.ende()))
                .containsExactly("Netto", "179,50", "Gesamt", "Grüße");
    }

    @ParameterizedTest
    @CsvSource({"1, 1", "3, 3000", "3000, 3", "40, 40"})
    void vertraegtWinzigeUndSchmaleBilder(int breite, int hoehe) throws IOException {
        assertThat(new Seitenerkennung(NICHTS)
                        .erkenne(new Graubild(breite, hoehe))
                        .text())
                .isEmpty();
    }

    private static Wortlage lage(Erkennung erkannt, String gesucht) {
        return erkannt.woerter().stream()
                .filter(w -> erkannt.text().substring(w.anfang(), w.ende()).equals(gesucht))
                .findFirst()
                .orElseThrow();
    }

    private static Texterkennung.Wort wort(String text, int sicherheit, int zeile, int absatz) {
        return new Texterkennung.Wort(text, 10, 10, 50, 30, sicherheit, zeile, absatz);
    }

    private static Texterkennung attrappe(List<Texterkennung.Wort> woerter) {
        return new Texterkennung() {
            @Override
            public List<Wort> erkenne(Graubild bild) {
                return woerter;
            }

            @Override
            public int vierteldrehungen(Graubild bild) {
                return 0;
            }
        };
    }

    private static Graubild leeresBlatt() {
        return new Graubild(BREITE, HOEHE);
    }

    /** Ein Blatt mit zwanzig Zeilen und einem Wort, dessen Mitte bei 1100, 1480 liegt. */
    private static Graubild seite(double grad) throws IOException {
        return seite(grad, stift -> {});
    }

    private static Graubild seite(double grad, Consumer<Graphics2D> weiteres) throws IOException {
        BufferedImage bild = new BufferedImage(BREITE, HOEHE, BufferedImage.TYPE_INT_RGB);
        Graphics2D stift = bild.createGraphics();
        stift.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        stift.setColor(new Color(235, 230, 215));
        stift.fillRect(0, 0, BREITE, HOEHE);
        stift.setColor(new Color(40, 40, 60));
        stift.rotate(Math.toRadians(grad), BREITE / 2.0, HOEHE / 2.0);
        try (InputStream schrift =
                SeitenerkennungTest.class.getResourceAsStream("/testsatz/schriften/LiberationSans-Regular.ttf")) {
            stift.setFont(Font.createFont(Font.TRUETYPE_FONT, schrift).deriveFont(34f));
        } catch (java.awt.FontFormatException e) {
            throw new IOException(e);
        }
        for (int i = 0; i < 20; i++) {
            stift.drawString("Zeile " + i + " mit erfundenem Text über Öfen und Gärten", 300, 400 + i * 50);
        }
        stift.drawString("Kundennummer", 1100 - stift.getFontMetrics().stringWidth("Kundennummer") / 2, 1492);
        weiteres.accept(stift);
        stift.dispose();
        return Graubild.aus(bild);
    }
}
