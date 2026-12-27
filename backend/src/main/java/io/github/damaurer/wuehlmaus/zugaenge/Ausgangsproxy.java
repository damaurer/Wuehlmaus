package io.github.damaurer.wuehlmaus.zugaenge;

import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;

/**
 * Der einzige Weg des Backends nach außen: ein SOCKS5-Proxy (RFC 1928), der nur eingestellte Ziele
 * durchlässt.
 *
 * <p>Im Betrieb läuft er mit {@link #main} in einem eigenen Container und braucht dort weder Spring
 * noch andere Bibliotheken. Namen löst er selbst auf und verbindet genau mit der geprüften Adresse.
 */
final class Ausgangsproxy implements AutoCloseable {

    static final int VERSION = 5;
    static final int VERBINDE = 1;
    /** Löst nur den Namen auf, ohne Verbindung. Diese Ergänzung zu SOCKS5 stammt von Tor. */
    static final int LOESE_AUF = 0xf0;

    static final int IPV4 = 1;
    static final int NAME = 3;
    static final int IPV6 = 4;

    static final int GELUNGEN = 0;
    static final int GESCHEITERT = 1;
    static final int NICHT_ERLAUBT = 2;
    static final int UNBEKANNT = 4;
    static final int ABGEWIESEN = 5;
    static final int KEINE_ANTWORT = 6;
    static final int BEFEHL_UNBEKANNT = 7;

    private static final int GEDULD_MILLIS = 10_000;

    /** Der Grund als Antwort im Protokoll SOCKS5. */
    private static final class Abgelehnt extends Exception {

        private final int grund;

        private Abgelehnt(int grund) {
            this.grund = grund;
        }
    }

    private final ServerSocket server;
    private final Zieldatei ziele;

    Ausgangsproxy(InetSocketAddress adresse, Path ziele) throws IOException {
        this.ziele = new Zieldatei(ziele);
        server = new ServerSocket();
        server.bind(adresse);
    }

    /** Angaben: Port und Datei mit den Zielen. */
    public static void main(String[] angaben) throws IOException {
        try (var proxy = new Ausgangsproxy(new InetSocketAddress(Integer.parseInt(angaben[0])), Path.of(angaben[1]))) {
            System.out.println("Der Ausgang ist bereit");
            proxy.laufe();
        }
    }

    int port() {
        return server.getLocalPort();
    }

    /** Nimmt Verbindungen an, bis {@link #close} aufgerufen wird. */
    void laufe() {
        while (!server.isClosed()) {
            try {
                Socket backend = server.accept();
                Thread.ofVirtual().name("ausgang").start(() -> bediene(backend));
            } catch (IOException e) {
                if (!server.isClosed()) {
                    // Zum Beispiel zu viele offene Verbindungen. Kurz warten, statt sich im Kreis zu drehen.
                    warte();
                }
            }
        }
    }

    @Override
    public void close() throws IOException {
        server.close();
    }

    private void bediene(Socket backend) {
        try (backend) {
            backend.setSoTimeout(GEDULD_MILLIS);
            var ein = new DataInputStream(backend.getInputStream());
            OutputStream aus = backend.getOutputStream();
            if (ein.readUnsignedByte() != VERSION) {
                return;
            }
            ein.readFully(new byte[ein.readUnsignedByte()]);
            aus.write(new byte[] {VERSION, 0}); // keine Anmeldung
            try {
                fuehreAus(backend, ein, aus);
            } catch (Abgelehnt e) {
                aus.write(antwort(e.grund, null));
            }
        } catch (IOException e) {
            // Eine Seite hat aufgelegt oder schweigt. Beide Verbindungen sind dann schon geschlossen.
        }
    }

    private void fuehreAus(Socket backend, DataInputStream ein, OutputStream aus) throws IOException, Abgelehnt {
        ein.readUnsignedByte(); // Version
        int befehl = ein.readUnsignedByte();
        ein.readUnsignedByte(); // frei
        String rechner = liesRechner(ein);
        int port = ein.readUnsignedShort();
        switch (befehl) {
            case VERBINDE -> {
                try (Socket ziel = verbinde(rechner, port)) {
                    aus.write(antwort(GELUNGEN, null));
                    leiteWeiter(backend, ziel, rechner, port);
                }
            }
            case LOESE_AUF -> {
                InetAddress[] adressen = loeseAuf(rechner);
                InetAddress auffaelligste = Arrays.stream(adressen)
                        .filter(adresse -> !Heimnetz.privat(adresse))
                        .findFirst()
                        .orElse(adressen[0]);
                aus.write(antwort(GELUNGEN, auffaelligste));
            }
            default -> throw new Abgelehnt(BEFEHL_UNBEKANNT);
        }
    }

    private Socket verbinde(String rechner, int port) throws Abgelehnt {
        // Erst die Liste: Zu einem nicht eingestellten Ziel geht auch keine Anfrage nach dem Namen hinaus.
        Zieldatei.Reichweite reichweite =
                ziele.reichweite(rechner, port).orElseThrow(() -> new Abgelehnt(NICHT_ERLAUBT));
        InetAddress[] adressen = loeseAuf(rechner);
        if (reichweite == Zieldatei.Reichweite.HEIMNETZ
                && !Arrays.stream(adressen).allMatch(Heimnetz::privat)) {
            throw new Abgelehnt(NICHT_ERLAUBT);
        }
        int grund = GESCHEITERT;
        for (InetAddress adresse : adressen) {
            Socket ziel = new Socket();
            try {
                ziel.connect(new InetSocketAddress(adresse, port), GEDULD_MILLIS);
                return ziel;
            } catch (IOException e) {
                schliesse(ziel);
                grund = switch (e) {
                    case ConnectException _ -> ABGEWIESEN;
                    case SocketTimeoutException _ -> KEINE_ANTWORT;
                    default -> GESCHEITERT;
                };
            }
        }
        throw new Abgelehnt(grund);
    }

    private static InetAddress[] loeseAuf(String rechner) throws Abgelehnt {
        try {
            return InetAddress.getAllByName(rechner);
        } catch (UnknownHostException e) {
            throw new Abgelehnt(UNBEKANNT);
        }
    }

    private void leiteWeiter(Socket backend, Socket ziel, String rechner, int port) throws IOException {
        // Ein LLM darf sich mit der Antwort Zeit lassen. Ist die Gegenseite weg, merkt das TCP selbst.
        backend.setSoTimeout(0);
        backend.setKeepAlive(true);
        ziel.setKeepAlive(true);
        // Kurze Fragen und Antworten im Wechsel, wie bei Postfächern, warteten sonst jedes Mal aufeinander.
        backend.setTcpNoDelay(true);
        ziel.setTcpNoDelay(true);
        Thread zurueck = Thread.ofVirtual().name("ausgang-zurueck").start(() -> {
            try {
                ziel.getInputStream().transferTo(backend.getOutputStream());
                backend.shutdownOutput();
            } catch (IOException e) {
                schliesse(backend);
                schliesse(ziel);
            }
        });
        try {
            InputStream ein = backend.getInputStream();
            byte[] puffer = new byte[16 * 1024];
            for (int n = ein.read(puffer); n != -1; n = ein.read(puffer)) {
                // Ein entferntes Ziel bekommt auch über eine offene Verbindung nichts mehr.
                if (ziele.reichweite(rechner, port).isEmpty()) {
                    return;
                }
                ziel.getOutputStream().write(puffer, 0, n);
            }
            ziel.shutdownOutput();
            zurueck.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String liesRechner(DataInputStream ein) throws IOException, Abgelehnt {
        int art = ein.readUnsignedByte();
        return switch (art) {
            case IPV4, IPV6 -> liesIp(ein, art).getHostAddress();
            case NAME -> {
                byte[] name = new byte[ein.readUnsignedByte()];
                ein.readFully(name);
                if (name.length == 0) {
                    throw new Abgelehnt(UNBEKANNT);
                }
                yield new String(name, StandardCharsets.US_ASCII);
            }
            default -> throw new EOFException();
        };
    }

    static InetAddress liesIp(DataInputStream ein, int art) throws IOException {
        byte[] adresse = new byte[art == IPV4 ? 4 : 16];
        ein.readFully(adresse);
        return InetAddress.getByAddress(adresse);
    }

    private static byte[] antwort(int ergebnis, InetAddress adresse) {
        byte[] ip = adresse == null ? new byte[4] : adresse.getAddress();
        return ByteBuffer.allocate(6 + ip.length)
                .put((byte) VERSION)
                .put((byte) ergebnis)
                .put((byte) 0)
                .put((byte) (ip.length == 4 ? IPV4 : IPV6))
                .put(ip)
                .putShort((short) 0)
                .array();
    }

    private static void schliesse(Socket socket) {
        try {
            socket.close();
        } catch (IOException e) {
            // Mehr lässt sich nicht tun.
        }
    }

    private static void warte() {
        try {
            Thread.sleep(100);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
