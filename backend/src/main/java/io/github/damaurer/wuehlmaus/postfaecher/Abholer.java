package io.github.damaurer.wuehlmaus.postfaecher;

import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Auftrag;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Nachsehauftrag;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Versandauftrag;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Spricht mit Mailservern und zerlegt ihre Nachrichten. Beides sind fremde Daten, an denen sich jemand versuchen kann,
 * der nur eine E-Mail schickt.
 *
 * <p>Im Betrieb läuft er mit {@link #main} in einem eigenen Container. Der teilt nur mit dem Backend ein Netz und sieht
 * weder Datenbank noch Dateien, LLM oder Internet. Er merkt sich nichts: Auch die Anmeldung bekommt er für jeden Abruf
 * neu. Wie beide miteinander sprechen, steht in {@link Abrufsprache}.
 */
final class Abholer implements AutoCloseable {

    /** So lange darf die zweite Verbindung eines Abrufs auf sich warten lassen. */
    private static final int GEDULD_SEKUNDEN = 10;

    private final ServerSocket server;
    private final Map<String, CompletableFuture<Socket>> leitungen = new ConcurrentHashMap<>();

    Abholer(InetSocketAddress adresse) throws IOException {
        server = new ServerSocket();
        server.bind(adresse);
    }

    /** Angabe: der Port. */
    public static void main(String[] angaben) throws IOException {
        try (var abholer = new Abholer(new InetSocketAddress(Integer.parseInt(angaben[0])))) {
            System.out.println("Der Abholer ist bereit");
            abholer.laufe();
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
                Thread.ofVirtual().name("abholer").start(() -> bediene(backend));
            } catch (IOException e) {
                if (!server.isClosed()) {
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
        try {
            backend.setSoTimeout(GEDULD_SEKUNDEN * 1000);
            backend.setTcpNoDelay(true); // Es sind viele kurze Fragen und Antworten.
            // Ohne Puffer: Was hinter der Kennung kommt, gehört bei einer Leitung schon dem Mailserver.
            var ein = new DataInputStream(backend.getInputStream());
            int art = ein.readUnsignedByte();
            String kennung = ein.readUTF();
            if (art == Abrufsprache.LEITUNG) {
                gibWeiter(kennung, backend);
            } else {
                try (backend) {
                    erledige(art, kennung, backend);
                }
            }
        } catch (IOException e) {
            schliesse(backend);
        }
    }

    private void gibWeiter(String kennung, Socket leitung) {
        var stelle = leitungen.computeIfAbsent(kennung, _ -> new CompletableFuture<>());
        stelle.complete(leitung);
        // Holt sie niemand ab, bleibt sie nicht offen.
        CompletableFuture.delayedExecutor(GEDULD_SEKUNDEN, TimeUnit.SECONDS).execute(() -> {
            if (leitungen.remove(kennung, stelle)) {
                schliesse(leitung);
            }
        });
    }

    private void erledige(int art, String kennung, Socket backend) throws IOException {
        var ein = new DataInputStream(new BufferedInputStream(backend.getInputStream()));
        var aus = new DataOutputStream(new BufferedOutputStream(backend.getOutputStream()));
        Arbeit arbeit = switch (art) {
            case Abrufsprache.AUFTRAG -> {
                Auftrag auftrag = Abrufsprache.lies(ein, Auftrag.class);
                yield leitung -> new Postfachleser(auftrag, leitung, ein, aus).lies();
            }
            case Abrufsprache.VERSAND -> {
                Versandauftrag auftrag = Abrufsprache.lies(ein, Versandauftrag.class);
                yield leitung -> new Postversand(auftrag, leitung, ein, aus).verschicke();
            }
            case Abrufsprache.NACHSEHEN -> {
                Nachsehauftrag auftrag = Abrufsprache.lies(ein, Nachsehauftrag.class);
                yield leitung -> new Gesendetes(auftrag, leitung, ein, aus).siehNach();
            }
            default -> throw new IOException("Unverständlicher Auftrag");
        };
        // Zwischen zwei Nachrichten speichert das Backend, auch auf langsame Freigaben.
        backend.setSoTimeout(10 * 60 * 1000);
        try (Socket leitung = leitung(kennung)) {
            leitung.setSoTimeout(0);
            arbeit.erledige(leitung);
        }
        aus.flush();
    }

    private interface Arbeit {
        void erledige(Socket leitung) throws IOException;
    }

    private Socket leitung(String kennung) throws IOException {
        var stelle = leitungen.computeIfAbsent(kennung, _ -> new CompletableFuture<>());
        try {
            return stelle.get(GEDULD_SEKUNDEN, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(e);
        } catch (ExecutionException | TimeoutException e) {
            throw new IOException("Die Verbindung zum Mailserver fehlt", e);
        } finally {
            leitungen.remove(kennung);
        }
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
