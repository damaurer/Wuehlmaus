package io.github.damaurer.wuehlmaus.zugaenge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.damaurer.wuehlmaus.api.Text;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class AusgangTest {

    private static final Text TEST = Text.von("allgemein.wortlaut", "text", "Test");

    private static final int GEDULD = 5_000;

    @TempDir
    private Path ordner;

    private final List<Ziel> eingestellt = new ArrayList<>();
    private Ausgang ausgang;
    private ServerSocket ziel;

    @BeforeEach
    void starte() throws IOException {
        ausgang = new Ausgang(List.of(() -> List.copyOf(eingestellt)), "", Path.of(""));
        ausgang.afterSingletonsInstantiated();
        ziel = new ServerSocket(0, 10, InetAddress.getLoopbackAddress());
        ziel.setSoTimeout(GEDULD);
    }

    @AfterEach
    void beende() throws IOException {
        ausgang.destroy();
        ziel.close();
    }

    @ParameterizedTest
    @ValueSource(strings = {"localhost", "LocalHost", "127.0.0.1"})
    void leitetZuEinemEingestelltenZielInBeideRichtungenWeiter(String rechner) throws IOException {
        stelleEin(new Ziel(rechner, ziel.getLocalPort(), TEST, TEST, false));

        try (Socket hin = verbinde(rechner, ziel.getLocalPort());
                Socket dort = ziel.accept()) {
            schreibe(hin, "Frage");
            hin.shutdownOutput();
            assertThat(dort.getInputStream().readAllBytes()).asString().isEqualTo("Frage");
            // Die Antwort kommt noch an, obwohl die Frage schon zu Ende ist.
            schreibe(dort, "Antwort");
            dort.shutdownOutput();
            assertThat(hin.getInputStream().readAllBytes()).asString().isEqualTo("Antwort");
        }
    }

    @Test
    void lehntJedesAndereZielAb() throws IOException {
        int port = ziel.getLocalPort();
        lehntAb("127.0.0.1", port);

        stelleEin(new Ziel("127.0.0.1", port == 65535 ? 1 : port + 1, TEST, TEST, true));
        lehntAb("127.0.0.1", port);

        stelleEin(new Ziel("127.0.0.1", port, TEST, TEST, false));
        lehntAb("localhost", port);
        ziel.setSoTimeout(200);
        assertThatThrownBy(ziel::accept).isInstanceOf(SocketTimeoutException.class);
    }

    @Test
    void ohneBestaetigungGehtNichtsAusDemHeimnetzHinaus() {
        stelleEin(new Ziel("192.0.2.1", 443, TEST, TEST, false));
        lehntAb("192.0.2.1", 443);
    }

    @Test
    void eineAenderungGiltSofortAuchFuerOffeneVerbindungen() throws IOException {
        int port = ziel.getLocalPort();
        stelleEin(new Ziel("127.0.0.1", port, TEST, TEST, false));
        try (Socket hin = verbinde("127.0.0.1", port);
                Socket dort = ziel.accept()) {
            dort.setSoTimeout(GEDULD);
            schreibe(hin, "a");
            assertThat(dort.getInputStream().read()).isEqualTo('a');

            stelleEin();
            schreibe(hin, "b");

            assertThat(dort.getInputStream().read()).isEqualTo(-1);
        }
        lehntAb("127.0.0.1", port);
    }

    @Test
    void unterscheidetUnbekannteNamenVonAusgeschaltetenGeraeten() throws IOException {
        int port = ziel.getLocalPort();
        ziel.close();
        stelleEin(
                new Ziel("gibt-es-nicht.invalid", 80, TEST, TEST, true),
                new Ziel("127.0.0.1", port, TEST, TEST, false));

        assertThatThrownBy(() -> verbinde("gibt-es-nicht.invalid", 80)).matches(Ausgang::unbekannt);
        assertThatThrownBy(() -> verbinde("127.0.0.1", port))
                .isInstanceOf(IOException.class)
                .matches(fehler -> !Ausgang.unbekannt(fehler) && !Ausgang.abgelehnt(fehler));
    }

    @ParameterizedTest
    @CsvSource({
        "192.168.178.20, HEIMNETZ",
        "10.1.2.3, HEIMNETZ",
        "172.31.0.1, HEIMNETZ",
        "127.0.0.1, HEIMNETZ",
        "localhost, HEIMNETZ",
        "[fd00::1], HEIMNETZ",
        "[::ffff:192.168.1.5], HEIMNETZ",
        "172.32.0.1, AUSSERHALB",
        "8.8.8.8, AUSSERHALB",
        "0.0.0.0, AUSSERHALB",
        "[2001:db8::1], AUSSERHALB",
        "[::ffff:8.8.8.8], AUSSERHALB",
        "gibt-es-nicht.invalid, UNBEKANNT"
    })
    void erkenntObEinRechnerImHeimnetzSteht(String rechner, Lage lage) {
        assertThat(ausgang.lage(rechner)).isEqualTo(lage);
    }

    @Test
    void sagtBescheidWennSichDieZieleNichtWeitergebenLassen() throws IOException {
        Path datei = ordner.resolve("fehlt").resolve("ziele");
        Ausgang gestoert = new Ausgang(List.of(), "127.0.0.1:1", datei);
        gestoert.aktualisiere();
        assertThat(gestoert.hinweis()).isPresent();

        Files.createDirectory(datei.getParent());
        gestoert.aktualisiere();
        assertThat(gestoert.hinweis()).isEmpty();
        assertThat(gestoert.lage("irgendwer"))
                .as("Ohne Proxy ist kein Name bekannt")
                .isEqualTo(Lage.UNBEKANNT);
    }

    private void stelleEin(Ziel... ziele) {
        eingestellt.clear();
        eingestellt.addAll(List.of(ziele));
        ausgang.aktualisiere();
    }

    private void lehntAb(String rechner, int port) {
        assertThatThrownBy(() -> verbinde(rechner, port)).matches(Ausgang::abgelehnt);
    }

    private Socket verbinde(String rechner, int port) throws IOException {
        Socket socket = new Socket(ausgang.proxy());
        socket.connect(InetSocketAddress.createUnresolved(rechner, port), GEDULD);
        socket.setSoTimeout(GEDULD);
        return socket;
    }

    private static void schreibe(Socket socket, String text) throws IOException {
        socket.getOutputStream().write(text.getBytes(StandardCharsets.UTF_8));
    }
}
