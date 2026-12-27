package io.github.damaurer.wuehlmaus.modelle;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.StandardProtocolFamily;
import java.net.StandardSocketOptions;
import java.net.UnixDomainSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.DatagramChannel;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Schickt das Wecksignal (Wake-on-LAN) an den PC mit dem LLM.
 *
 * <p>Im Betrieb läuft er mit {@link #main} in einem eigenen Container und braucht dort weder Spring noch andere
 * Bibliotheken. Das Signal ist ein Rundruf, und den lässt Docker nur am Netz des Geräts selbst hinaus. Deshalb
 * öffnet er keinen Port: Das Backend spricht mit ihm über einen Socket in einem gemeinsamen Ordner. Er versteht
 * nur eine Frage und einen Befehl, und außer der MAC-Adresse bestimmt niemand, was er sendet.
 */
final class Wecker implements AutoCloseable {

    /** Ob er da ist. */
    static final String DA = "da";

    static final String WECKE = "wecke ";
    static final String GESENDET = "gesendet";
    static final String KEIN_NETZ = "kein-netz";
    static final String UNVERSTANDEN = "unverstanden";

    static final int ZEILE_HOECHSTENS = 64;

    static final Pattern MAC = Pattern.compile("[0-9a-f]{2}(?::[0-9a-f]{2}){5}");

    /** Üblich für Wake-on-LAN. Die Netzwerkkarte erkennt das Signal am Inhalt, der Port ist ihr gleich. */
    private static final int PORT = 9;

    /** UDP darf verloren gehen. */
    private static final int WIEDERHOLUNGEN = 3;

    /** Netze, die Docker selbst angelegt hat. Darin steht kein PC. */
    private static final Pattern VON_DOCKER = Pattern.compile("docker\\d+|br-[0-9a-f]{12}|veth.*");

    /** Wohin ein Rundruf geht. */
    @FunctionalInterface
    interface Rundrufe {
        List<InetSocketAddress> adressen() throws IOException;
    }

    private final Path socket;
    private final Rundrufe rundrufe;
    private final ServerSocketChannel server;

    Wecker(Path socket, Rundrufe rundrufe) throws IOException {
        this.socket = socket;
        this.rundrufe = rundrufe;
        Files.deleteIfExists(socket); // Bleibt nach einem Absturz liegen.
        server = ServerSocketChannel.open(StandardProtocolFamily.UNIX);
        server.bind(UnixDomainSocketAddress.of(socket));
    }

    /** Angabe: wo der Socket liegen soll. */
    public static void main(String[] angaben) throws IOException {
        try (var wecker = new Wecker(Path.of(angaben[0]), Wecker::imHeimnetz)) {
            System.out.println("Der Wecker ist bereit");
            wecker.laufe();
        }
    }

    /** Nimmt Befehle an, bis {@link #close} aufgerufen wird. */
    void laufe() throws IOException {
        while (server.isOpen()) {
            try {
                SocketChannel backend = server.accept();
                Thread.ofVirtual().name("wecker").start(() -> bediene(backend));
            } catch (ClosedChannelException e) {
                return;
            }
        }
    }

    @Override
    public void close() throws IOException {
        server.close();
        Files.deleteIfExists(socket);
    }

    private void bediene(SocketChannel backend) {
        try (backend) {
            String befehl = liesZeile(backend);
            String antwort;
            if (befehl.equals(DA)) {
                antwort = DA;
            } else if (befehl.startsWith(WECKE)
                    && MAC.matcher(befehl.substring(WECKE.length())).matches()) {
                antwort = sende(befehl.substring(WECKE.length()), rundrufe.adressen()) ? GESENDET : KEIN_NETZ;
            } else {
                antwort = UNVERSTANDEN;
            }
            schreibeZeile(backend, antwort);
        } catch (IOException e) {
            System.err.println("Ein Befehl ist gescheitert: " + e.getClass().getSimpleName());
        }
    }

    /** @return ob es wenigstens in ein Netz hinausging. Ob es ankam, sagt niemand */
    static boolean sende(String mac, List<InetSocketAddress> ziele) throws IOException {
        byte[] signal = signal(mac);
        boolean gesendet = false;
        try (DatagramChannel kanal = DatagramChannel.open(StandardProtocolFamily.INET)) {
            kanal.setOption(StandardSocketOptions.SO_BROADCAST, true);
            for (InetSocketAddress ziel : ziele) {
                try {
                    for (int i = 0; i < WIEDERHOLUNGEN; i++) {
                        kanal.send(ByteBuffer.wrap(signal), ziel);
                    }
                    gesendet = true;
                } catch (IOException e) {
                    // Zum Beispiel eine Schnittstelle, die gerade verschwindet. Vielleicht geht es über eine andere.
                }
            }
        }
        return gesendet;
    }

    /** Sechsmal FF, dann sechzehnmal die MAC-Adresse. */
    static byte[] signal(String mac) {
        byte[] adresse = new byte[6];
        String[] teile = mac.split(":");
        for (int i = 0; i < adresse.length; i++) {
            adresse[i] = (byte) Integer.parseInt(teile[i], 16);
        }
        ByteBuffer signal = ByteBuffer.allocate(6 + 16 * adresse.length);
        for (int i = 0; i < 6; i++) {
            signal.put((byte) 0xff);
        }
        for (int i = 0; i < 16; i++) {
            signal.put(adresse);
        }
        return signal.array();
    }

    /** Je Netz einzeln: Ein Rundruf an alle nähme nur den Weg, über den das Gerät ins Internet geht. */
    static List<InetSocketAddress> imHeimnetz() throws IOException {
        List<InetSocketAddress> adressen = new ArrayList<>();
        for (NetworkInterface netz : NetworkInterface.networkInterfaces().toList()) {
            if (!netz.isUp()
                    || netz.isLoopback()
                    || VON_DOCKER.matcher(netz.getName()).matches()) {
                continue;
            }
            netz.getInterfaceAddresses().stream()
                    .map(InterfaceAddress::getBroadcast)
                    .filter(Objects::nonNull)
                    .map(adresse -> new InetSocketAddress(adresse, PORT))
                    .forEach(adressen::add);
        }
        return adressen;
    }

    static String liesZeile(SocketChannel kanal) throws IOException {
        ByteBuffer puffer = ByteBuffer.allocate(ZEILE_HOECHSTENS);
        while (puffer.hasRemaining() && kanal.read(puffer) != -1) {
            if (puffer.get(puffer.position() - 1) == '\n') {
                return new String(puffer.array(), 0, puffer.position() - 1, StandardCharsets.US_ASCII);
            }
        }
        return "";
    }

    static void schreibeZeile(SocketChannel kanal, String zeile) throws IOException {
        ByteBuffer puffer = ByteBuffer.wrap((zeile + "\n").getBytes(StandardCharsets.US_ASCII));
        while (puffer.hasRemaining()) {
            kanal.write(puffer);
        }
    }
}
