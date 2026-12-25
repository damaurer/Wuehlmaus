package io.github.damaurer.wuehlmaus.modelle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIOException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ModelldownloadTest {

    private static final byte[] INHALT = new byte[300_000];

    static {
        new Random(1).nextBytes(INHALT);
    }

    @TempDir
    private Path ordner;

    private final List<String> bereiche = new ArrayList<>();
    private HttpServer server;
    private boolean kenntBereiche = true;
    /** Danach bricht die Verbindung ab. */
    private int sendetHoechstens = Integer.MAX_VALUE;

    private Path ziel;
    private Modelldownload download;

    @BeforeEach
    void starte() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", this::antworte);
        server.start();
        ziel = ordner.resolve("modell.gguf");
        download = download(
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(INHALT)));
    }

    @AfterEach
    void beende() {
        server.stop(0);
    }

    @Test
    void laedtNurEinmal() throws IOException {
        download.lade();
        download.lade();

        assertThat(ziel).hasBinaryContent(INHALT);
        assertThat(bereiche).hasSize(1);
        assertThat(ordner).isDirectoryNotContaining("glob:**.teil");
    }

    @Test
    void setztNachEinemAbbruchFort() throws IOException {
        brichAb();
        assertThat(ziel).doesNotExist();

        download.lade();

        assertThat(ziel).hasBinaryContent(INHALT);
        assertThat(bereiche).last().asString().matches("bytes=[1-9]\\d*-");
    }

    @Test
    void beginntVonVornWennDerServerNichtFortsetzenKann() throws IOException {
        brichAb();
        kenntBereiche = false;

        download.lade();

        assertThat(ziel).hasBinaryContent(INHALT);
    }

    @Test
    void endetAuchWennNurDasUmbenennenFehlte() throws IOException {
        Files.write(ordner.resolve("modell.gguf.teil"), INHALT);

        download.lade();

        assertThat(ziel).hasBinaryContent(INHALT);
    }

    @Test
    void verwirftFalschenInhalt() {
        assertThatThrownBy(() -> download("00".repeat(32)).lade()).isInstanceOf(Modelldownload.FalscherInhalt.class);

        assertThat(ordner).isEmptyDirectory();
    }

    @Test
    void laedtMehrereAuchWennEinesFalschIst() throws Exception {
        String summe =
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(INHALT));
        String quelle = "http://127.0.0.1:" + server.getAddress().getPort() + "/modell.gguf";
        Path falsch = ordner.resolve("falsch.gguf");

        Modelldownload.main(new String[] {quelle, "00".repeat(32), falsch.toString(), quelle, summe, ziel.toString()});

        assertThat(ziel).hasBinaryContent(INHALT);
        assertThat(falsch).doesNotExist();
    }

    private void brichAb() {
        sendetHoechstens = 200_000;
        assertThatIOException().isThrownBy(download::lade);
        sendetHoechstens = Integer.MAX_VALUE;
    }

    private Modelldownload download(String sha256) {
        URI quelle = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/modell.gguf");
        return new Modelldownload(quelle, sha256, ziel);
    }

    private void antworte(HttpExchange aufruf) throws IOException {
        try (aufruf) {
            String bereich = aufruf.getRequestHeaders().getFirst("Range");
            bereiche.add(String.valueOf(bereich));
            int ab = bereich == null || !kenntBereiche ? 0 : Integer.parseInt(bereich.replaceAll("\\D", ""));
            if (ab >= INHALT.length) {
                aufruf.sendResponseHeaders(416, -1);
                return;
            }
            aufruf.sendResponseHeaders(ab == 0 ? 200 : 206, INHALT.length - ab);
            byte[] rest = Arrays.copyOfRange(INHALT, ab, INHALT.length);
            aufruf.getResponseBody().write(rest, 0, Math.min(rest.length, sendetHoechstens));
        }
    }
}
