package io.github.damaurer.wuehlmaus.einlesen;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import io.github.damaurer.wuehlmaus.ablage.Dateiquelle;
import io.github.damaurer.wuehlmaus.ablage.Eintrag;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class VollstaendigkeitTest {

    @ParameterizedTest
    @ValueSource(strings = {"png", "jpg", "tiff", "bmp"})
    void einGanzesBildIstVollstaendig(String format) throws IOException {
        assertThat(fehltDasEnde(bild(format))).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"png", "jpg"})
    void einemHalbenBildFehltDasEnde(String format) throws IOException {
        byte[] bild = bild(format);
        assertThat(fehltDasEnde(Arrays.copyOf(bild, bild.length / 2))).isTrue();
        assertThat(fehltDasEnde(Arrays.copyOf(bild, 20))).isTrue();
    }

    @Test
    void hinterEinemFotoDarfNochEinVideoStehen() throws IOException {
        byte[] foto = bild("jpg");
        byte[] mitVideo = Arrays.copyOf(foto, foto.length + 5000);
        assertThat(fehltDasEnde(mitVideo)).isFalse();
    }

    @Test
    void einTiffOhneVerzeichnisWirdNochGeschrieben() {
        assertThat(fehltDasEnde(new byte[] {'I', 'I', 42, 0, 0, 0, 0, 0, 1, 2, 3, 4}))
                .isTrue();
        assertThat(fehltDasEnde(new byte[] {'M', 'M', 0, 42, 0, 0, 0, 100, 1, 2, 3, 4}))
                .isTrue();
        assertThat(fehltDasEnde(new byte[] {'M', 'M', 0, 42, 0, 0, 0, 8, 1, 2, 3, 4}))
                .isFalse();
    }

    @Test
    void einPdfHoertMitSeinerEndmarkeAuf() {
        assertThat(fehltDasEnde(text("%PDF-1.7\nerste Seite"))).isTrue();
        assertThat(fehltDasEnde(text("%PDF-1.7\nerste Seite\n%%EOF"))).isFalse();
        assertThat(fehltDasEnde(text("%PDF-1.7\nerste Seite\n%%EOF\n" + " ".repeat(500))))
                .isFalse();
    }

    @Test
    void einOfficeDokumentBrauchtSeinInhaltsverzeichnis() throws IOException {
        var ziel = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(ziel)) {
            zip.setComment("Bemerkung ".repeat(300));
            zip.putNextEntry(new ZipEntry("word/document.xml"));
            zip.write(text("<w:document/>"));
        }
        byte[] docx = ziel.toByteArray();
        assertThat(fehltDasEnde(docx)).isFalse();
        assertThat(fehltDasEnde(Arrays.copyOf(docx, 60))).isTrue();
    }

    @Test
    void reservierterPlatzIstNochKeineDatei() {
        assertThat(fehltDasEnde(new byte[4096])).isTrue();
    }

    @Test
    void woNichtsZuErkennenIstFehltNichts() {
        assertThat(fehltDasEnde(text("Hallo"))).isFalse();
        assertThat(fehltDasEnde(text("Ein längerer Text ohne jede Endmarke"))).isFalse();
    }

    private static boolean fehltDasEnde(byte[] inhalt) {
        try {
            Dateiquelle quelle = mock();
            when(quelle.lies(any())).thenAnswer(aufruf -> new ByteArrayInputStream(inhalt));
            return Vollstaendigkeit.fehltDasEnde(
                    quelle, new Eintrag.Datei(new Ablagepfad("datei"), inhalt.length, Instant.now()));
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private static byte[] bild(String format) throws IOException {
        var bild = new BufferedImage(300, 300, BufferedImage.TYPE_INT_RGB);
        for (int i = 0; i < 90_000; i++) {
            bild.setRGB(i % 300, i / 300, i * 7919);
        }
        var ziel = new ByteArrayOutputStream();
        assertThat(ImageIO.write(bild, format, ziel)).isTrue();
        return ziel.toByteArray();
    }

    private static byte[] text(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
