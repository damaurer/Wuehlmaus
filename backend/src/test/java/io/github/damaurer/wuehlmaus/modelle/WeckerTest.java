package io.github.damaurer.wuehlmaus.modelle;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class WeckerTest {

    @TempDir
    private Path ordner;

    @Test
    void dasSignalKommtAn() throws Exception {
        try (var wecker = new Weckattrappe(ordner.resolve("wecker"))) {
            var signal = new Wecksignal(ordner.resolve("wecker").toString());
            assertThat(signal.moeglich()).isTrue();
            assertThat(signal.sende(Weckattrappe.MAC)).isEqualTo(Wecksignal.Ausgang.GESENDET);
            for (int i = 0; wecker.signale.get() < 3 && i < 100; i++) {
                Thread.sleep(20);
            }
            assertThat(wecker.signale).hasValue(3);
        }
    }

    /** Mehr als wecken kann er nicht, auch wenn jemand im Backend es versucht. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "wecke",
                "wecke 3c:7c:3f:12:a4",
                "wecke 3c:7c:3f:12:a4:9e 192.168.1.1",
                "WECKE 3c:7c:3f:12:a4:9e",
                "GET / HTTP/1.1"
            })
    void anderesVerstehtErNicht(String befehl) throws Exception {
        try (var wecker = new Weckattrappe(ordner.resolve("wecker"));
                var backend = SocketChannel.open(UnixDomainSocketAddress.of(ordner.resolve("wecker")))) {
            Wecker.schreibeZeile(backend, befehl);
            assertThat(Wecker.liesZeile(backend)).isEqualTo(Wecker.UNVERSTANDEN);
            assertThat(wecker.signale).hasValue(0);
        }
    }

    @Test
    void ohneContainerIstWeckenNichtMoeglich() {
        var signal = new Wecksignal(ordner.resolve("wecker").toString());
        assertThat(signal.moeglich()).isFalse();
        assertThat(signal.sende(Weckattrappe.MAC)).isEqualTo(Wecksignal.Ausgang.OHNE_WECKER);
    }

    @Test
    void nachEinemAbsturzStartetErWieder() throws Exception {
        Path socket = ordner.resolve("wecker");
        try (var alt = ServerSocketChannel.open(StandardProtocolFamily.UNIX)) {
            alt.bind(UnixDomainSocketAddress.of(socket)); // Die Datei bleibt nach dem Schließen liegen.
        }
        assertThat(socket).exists();
        try (var wecker = new Weckattrappe(socket)) {
            assertThat(new Wecksignal(socket.toString()).moeglich()).isTrue();
        }
    }

    @Test
    void ohneNetzSagtErDas() throws Exception {
        assertThat(Wecker.sende(Weckattrappe.MAC, List.of())).isFalse();
    }
}
