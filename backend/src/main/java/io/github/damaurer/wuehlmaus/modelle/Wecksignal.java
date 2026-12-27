package io.github.damaurer.wuehlmaus.modelle;

import java.io.IOException;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.SocketChannel;
import java.nio.file.Path;
import java.time.Duration;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Der Weg zum {@link Wecker}. Ohne Angabe eines Sockets sendet das Backend selbst, so wie beim Entwickeln. */
@Component
class Wecksignal {

    enum Ausgang {
        GESENDET,
        /** Der Container läuft nicht. */
        OHNE_WECKER,
        /** Er sieht kein Netz, in das er rufen könnte. */
        OHNE_NETZ
    }

    private static final Duration GEDULD = Duration.ofSeconds(5);

    private final @Nullable Path socket;

    Wecksignal(@Value("${wuehlmaus.wecken.wecker}") String socket) {
        this.socket = socket.isEmpty() ? null : Path.of(socket);
    }

    boolean moeglich() {
        return socket == null || Wecker.DA.equals(frage(Wecker.DA));
    }

    Ausgang sende(String mac) {
        if (socket == null) {
            try {
                return Wecker.sende(mac, Wecker.imHeimnetz()) ? Ausgang.GESENDET : Ausgang.OHNE_NETZ;
            } catch (IOException e) {
                return Ausgang.OHNE_NETZ;
            }
        }
        return switch (frage(Wecker.WECKE + mac)) {
            case Wecker.GESENDET -> Ausgang.GESENDET;
            case Wecker.KEIN_NETZ -> Ausgang.OHNE_NETZ;
            default -> Ausgang.OHNE_WECKER;
        };
    }

    /** @return leer, wenn niemand antwortet */
    private String frage(String befehl) {
        try (SocketChannel wecker = SocketChannel.open(UnixDomainSocketAddress.of(socket))) {
            // Ein solcher Socket kennt keine Frist. Schließen beendet das Warten.
            Thread frist = Thread.ofVirtual().name("wecker-frist").start(() -> {
                try {
                    Thread.sleep(GEDULD);
                    wecker.close();
                } catch (InterruptedException | IOException e) {
                    // Die Antwort kam rechtzeitig.
                }
            });
            try {
                Wecker.schreibeZeile(wecker, befehl);
                return Wecker.liesZeile(wecker);
            } finally {
                frist.interrupt();
            }
        } catch (IOException e) {
            return "";
        }
    }
}
