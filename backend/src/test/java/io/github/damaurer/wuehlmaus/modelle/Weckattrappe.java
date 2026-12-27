package io.github.damaurer.wuehlmaus.modelle;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/** Für Tests aller Module: der echte {@link Wecker} und eine Netzwerkkarte, die auf das Signal für ihre MAC hört. */
public final class Weckattrappe implements AutoCloseable {

    public static final String MAC = "3c:7c:3f:12:a4:9e";

    private static final String SIGNAL = "ff".repeat(6) + MAC.replace(":", "").repeat(16);

    /** Was beim Wecken geschieht. */
    public volatile Runnable aufwachen = () -> {};

    /** So viele Signale kamen an, dreimal so viele wie Aufrufe. */
    public final AtomicInteger signale = new AtomicInteger();

    private final DatagramSocket karte = new DatagramSocket(0, InetAddress.getLoopbackAddress());
    private final Wecker wecker;

    public Weckattrappe(Path socket) throws IOException {
        wecker = new Wecker(
                socket, () -> List.of(new InetSocketAddress(InetAddress.getLoopbackAddress(), karte.getLocalPort())));
        Thread.ofVirtual().start(() -> {
            try {
                wecker.laufe();
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        });
        Thread.ofVirtual().start(this::lausche);
    }

    private void lausche() {
        try {
            while (true) {
                var paket = new DatagramPacket(new byte[200], 200);
                karte.receive(paket);
                if (HexFormat.of()
                        .formatHex(paket.getData(), 0, paket.getLength())
                        .equals(SIGNAL)) {
                    signale.incrementAndGet();
                    aufwachen.run();
                }
            }
        } catch (IOException e) {
            // Der Test ist vorbei.
        }
    }

    @Override
    public void close() throws IOException {
        karte.close();
        wecker.close();
    }
}
