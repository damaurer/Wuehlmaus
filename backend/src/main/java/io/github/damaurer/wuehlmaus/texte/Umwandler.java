package io.github.damaurer.wuehlmaus.texte;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.function.BiFunction;
import java.util.function.Predicate;
import javax.imageio.IIOException;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.spi.IIORegistry;
import javax.imageio.spi.ImageReaderSpi;
import javax.imageio.stream.ImageInputStream;
import org.jspecify.annotations.Nullable;
import org.springframework.util.FileSystemUtils;

/**
 * Bringt Java Bildformate bei, die es nicht kennt: HEIC von iPhones und JPEG 2000, das in manchen PDF
 * steckt. Kleine Programme aus dem Image machen daraus PNG. Fehlt eines, bleibt nur dieses Format unlesbar.
 */
final class Umwandler extends ImageReader {

    private static final int KOPF = 12;

    private enum Format {
        HEIC(
                ".heic",
                (von, nach) -> List.of("heif-convert", von, nach),
                kopf -> kopf.startsWith("ftyp", 4)
                        && List.of("heic", "heix", "hevc", "heim", "heis", "mif1", "msf1")
                                .contains(kopf.substring(8))),
        JPEG2000(
                ".jp2",
                (von, nach) -> List.of("opj_decompress", "-i", von, "-o", nach),
                kopf -> kopf.startsWith("jP  ", 4)),
        /** JPEG 2000 ohne Hülle */
        JPEG2000_ROH(".j2k", JPEG2000.befehl, kopf -> kopf.startsWith("\u00ff\u004f\u00ff\u0051"));

        private final String endung;
        private final BiFunction<String, String, List<String>> befehl;
        private final Predicate<String> passt;

        Format(String endung, BiFunction<String, String, List<String>> befehl, Predicate<String> passt) {
            this.endung = endung;
            this.befehl = befehl;
            this.passt = passt;
        }
    }

    /** Danach kann {@link ImageIO} und damit auch PDFBox die Formate lesen. Mehrfaches Melden schadet nicht. */
    static synchronized void melde() {
        IIORegistry verzeichnis = IIORegistry.getDefaultInstance();
        if (verzeichnis.getServiceProviderByClass(Anbieter.class) == null) {
            verzeichnis.registerServiceProvider(new Anbieter());
        }
    }

    private @Nullable ImageReader png;
    private @Nullable ImageInputStream offen;

    private Umwandler(ImageReaderSpi anbieter) {
        super(anbieter);
    }

    private ImageReader png() throws IOException {
        if (png != null) {
            return png;
        }
        ImageInputStream quelle = (ImageInputStream) getInput();
        Format format = Anbieter.format(quelle);
        if (format == null) {
            throw new IIOException("Unbekanntes Bildformat");
        }
        Path ordner = Files.createTempDirectory("umwandler");
        Path von = ordner.resolve("bild" + format.endung);
        Path nach = ordner.resolve("bild.png");
        try {
            try (var ziel = Files.newOutputStream(von)) {
                byte[] puffer = new byte[64 * 1024];
                quelle.seek(0);
                for (int n = quelle.read(puffer); n >= 0; n = quelle.read(puffer)) {
                    ziel.write(puffer, 0, n);
                }
            }
            int ergebnis = new ProcessBuilder(format.befehl.apply(von.toString(), nach.toString()))
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start()
                    .waitFor();
            if (ergebnis != 0 || Files.notExists(nach)) {
                throw new IIOException("Das Bild lässt sich nicht umwandeln");
            }
            offen = ImageIO.createImageInputStream(new ByteArrayInputStream(Files.readAllBytes(nach)));
            png = ImageIO.getImageReadersByFormatName("png").next();
            png.setInput(offen);
            return png;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(e);
        } finally {
            FileSystemUtils.deleteRecursively(ordner);
        }
    }

    @Override
    public BufferedImage read(int nr, ImageReadParam angaben) throws IOException {
        return png().read(nr, angaben);
    }

    @Override
    public int getWidth(int nr) throws IOException {
        return png().getWidth(nr);
    }

    @Override
    public int getHeight(int nr) throws IOException {
        return png().getHeight(nr);
    }

    @Override
    public Iterator<ImageTypeSpecifier> getImageTypes(int nr) throws IOException {
        return png().getImageTypes(nr);
    }

    @Override
    public int getNumImages(boolean suchen) {
        return 1;
    }

    @Override
    public @Nullable IIOMetadata getStreamMetadata() {
        return null;
    }

    @Override
    public @Nullable IIOMetadata getImageMetadata(int nr) {
        return null;
    }

    @Override
    public void dispose() {
        reset();
    }

    @Override
    public void reset() {
        super.reset();
        if (png != null) {
            png.dispose();
            png = null;
        }
        if (offen != null) {
            try {
                offen.close();
            } catch (IOException e) {
                // Es wurde nur gelesen.
            }
            offen = null;
        }
    }

    private static final class Anbieter extends ImageReaderSpi {

        Anbieter() {
            super(
                    "Wühlmaus",
                    "1",
                    new String[] {"heic", "jpeg2000", "JPEG2000"},
                    null,
                    null,
                    Umwandler.class.getName(),
                    new Class<?>[] {ImageInputStream.class},
                    null,
                    false,
                    null,
                    null,
                    null,
                    null,
                    false,
                    null,
                    null,
                    null,
                    null);
        }

        static @Nullable Format format(ImageInputStream quelle) throws IOException {
            byte[] kopf = new byte[KOPF];
            quelle.mark();
            try {
                quelle.seek(0);
                if (quelle.read(kopf) < KOPF) {
                    return null;
                }
            } finally {
                quelle.reset();
            }
            String zeichen = new String(kopf, StandardCharsets.ISO_8859_1);
            for (Format format : Format.values()) {
                if (format.passt.test(zeichen)) {
                    return format;
                }
            }
            return null;
        }

        @Override
        public boolean canDecodeInput(Object quelle) throws IOException {
            return quelle instanceof ImageInputStream bild && format(bild) != null;
        }

        @Override
        public ImageReader createReaderInstance(Object ohne) {
            return new Umwandler(this);
        }

        @Override
        public String getDescription(Locale sprache) {
            return "HEIC und JPEG 2000 über eigene Programme";
        }
    }
}
