package io.github.damaurer.wuehlmaus.texte;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

class UnterschriftsbildTest {

    @Test
    void schneidetDenRandWegUndVerkleinert() throws Exception {
        BufferedImage bild =
                lies(Unterschriftsbild.bereite(Testunterschrift.png(2000, 900)).orElseThrow());
        assertThat(bild.getWidth()).isEqualTo(1200);
        assertThat(bild.getHeight()).isLessThanOrEqualTo(600);
        assertThat(bild.getColorModel().hasAlpha()).isTrue();

        BufferedImage klein =
                lies(Unterschriftsbild.bereite(Testunterschrift.png(300, 120)).orElseThrow());
        assertThat(klein.getWidth()).isLessThan(300);
        assertThat(klein.getHeight()).isLessThan(120);
    }

    @Test
    void nimmtNurEineSchriftAufDurchsichtigemGrund() throws Exception {
        assertThat(Unterschriftsbild.bereite("kein Bild".getBytes(StandardCharsets.UTF_8)))
                .isEmpty();
        assertThat(Unterschriftsbild.bereite(new byte[0])).isEmpty();
        assertThat(Unterschriftsbild.bereite(new byte[Unterschriftsbild.BYTES_HOECHSTENS + 1]))
                .isEmpty();
        assertThat(Unterschriftsbild.bereite(
                        Testunterschrift.png(new BufferedImage(200, 80, BufferedImage.TYPE_INT_ARGB))))
                .as("leer")
                .isEmpty();
        BufferedImage foto = new BufferedImage(200, 80, BufferedImage.TYPE_INT_RGB);
        Graphics2D stift = foto.createGraphics();
        stift.setColor(Color.WHITE);
        stift.fillRect(0, 0, 200, 80);
        stift.dispose();
        assertThat(Unterschriftsbild.bereite(Testunterschrift.png(foto)))
                .as("verdeckt das Blatt")
                .isEmpty();
        // Ausgepackt wären das 400 MB.
        assertThat(Unterschriftsbild.bereite(
                        Testunterschrift.png(new BufferedImage(10_000, 10_000, BufferedImage.TYPE_BYTE_BINARY))))
                .isEmpty();
    }

    private static BufferedImage lies(byte[] png) throws Exception {
        return ImageIO.read(new ByteArrayInputStream(png));
    }
}
