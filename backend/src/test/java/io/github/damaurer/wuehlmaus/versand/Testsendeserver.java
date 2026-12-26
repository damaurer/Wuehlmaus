package io.github.damaurer.wuehlmaus.versand;

import io.github.damaurer.wuehlmaus.postfaecher.Testmailserver;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import org.jspecify.annotations.Nullable;

/** Nimmt E-Mails an und lässt sich an jeder Stelle unterbrechen. */
final class Testsendeserver implements AutoCloseable {

    /** Der Reihe nach, was ein Mailserver zu hören bekommt. */
    enum Stelle {
        BEGRUESSUNG,
        VORSTELLUNG,
        ANMELDUNG,
        ABSENDER,
        EMPFAENGER,
        DATEN,
        /** Mitten im Inhalt */
        INHALT,
        /** Sie ist angenommen, die Antwort kommt aber nie an */
        ANTWORT
    }

    private final ServerSocket server;
    private final SSLContext tls;
    private final boolean starttls;

    final List<String> angenommen = new CopyOnWriteArrayList<>();
    final List<String> befehle = new CopyOnWriteArrayList<>();

    /** Hier bricht die Verbindung ab. */
    volatile @Nullable Stelle abbruch;

    /** Statt der üblichen Antwort an dieser Stelle. */
    volatile @Nullable Stelle absage;

    volatile String absagetext = "550 5.7.1 Nein";

    /** Bekommt jede angenommene Nachricht, noch vor der Antwort. */
    volatile Consumer<String> danach = nachricht -> {};

    Testsendeserver(SSLContext tls, boolean starttls) throws IOException {
        this.tls = tls;
        this.starttls = starttls;
        server = new ServerSocket(0, 50, InetAddress.getByName("localhost"));
        Thread.ofVirtual().start(this::laufe);
    }

    int port() {
        return server.getLocalPort();
    }

    @Override
    public void close() throws IOException {
        server.close();
    }

    private void laufe() {
        while (!server.isClosed()) {
            try {
                Socket einer = server.accept();
                Thread.ofVirtual().start(() -> bediene(einer));
            } catch (IOException e) {
                // Der Test ist zu Ende.
            }
        }
    }

    private void bediene(Socket einer) {
        try (einer) {
            einer.setTcpNoDelay(true);
            if (starttls) {
                sprich(einer, false, true);
            } else {
                sprich(verschluesselt(einer), true, true);
            }
        } catch (IOException e) {
            // Die Gegenseite ist weg.
        }
    }

    private Socket verschluesselt(Socket einer) throws IOException {
        var sicher = (SSLSocket) tls.getSocketFactory().createSocket(einer, null, einer.getPort(), true);
        sicher.setUseClientMode(false);
        return sicher;
    }

    private void sprich(Socket einer, boolean sicher, boolean begruesse) throws IOException {
        var ein = new BufferedReader(new InputStreamReader(einer.getInputStream(), StandardCharsets.UTF_8));
        OutputStream aus = einer.getOutputStream();
        if (begruesse && !antworte(aus, Stelle.BEGRUESSUNG, "220 localhost")) {
            return;
        }
        for (String zeile = ein.readLine(); zeile != null; zeile = ein.readLine()) {
            befehle.add(zeile);
            String befehl = zeile.split(" ")[0].toUpperCase(Locale.ROOT);
            boolean weiter = switch (befehl) {
                case "EHLO" ->
                    antworte(
                            aus,
                            Stelle.VORSTELLUNG,
                            "250-localhost\r\n250-CHUNKING\r\n250-8BITMIME\r\n"
                                    + (sicher ? "250 AUTH PLAIN" : "250 STARTTLS"));
                case "STARTTLS" -> {
                    antworte(aus, null, "220 Bitte");
                    sprich(verschluesselt(einer), true, false);
                    yield false;
                }
                case "AUTH" ->
                    zeile.equals("AUTH PLAIN")
                            ? antworte(aus, null, "334 ") && pruefe(aus, ein.readLine())
                            : pruefe(aus, zeile.substring("AUTH PLAIN ".length()));
                case "MAIL" -> antworte(aus, Stelle.ABSENDER, "250 Ok");
                case "RCPT" -> antworte(aus, Stelle.EMPFAENGER, "250 Ok");
                case "DATA" -> antworte(aus, Stelle.DATEN, "354 Los") && (absage == Stelle.DATEN || nimm(ein, aus));
                case "QUIT" -> {
                    antworte(aus, null, "221 Tschüss");
                    yield false;
                }
                default -> antworte(aus, null, "250 Ok");
            };
            if (!weiter) {
                return;
            }
        }
    }

    private boolean pruefe(OutputStream aus, String anmeldung) throws IOException {
        String gelesen = new String(Base64.getDecoder().decode(anmeldung), StandardCharsets.UTF_8);
        return gelesen.endsWith("\0" + Testmailserver.PASSWORT)
                ? antworte(aus, Stelle.ANMELDUNG, "235 Willkommen")
                : antworte(aus, null, "535 5.7.8 Falsch");
    }

    private boolean nimm(BufferedReader ein, OutputStream aus) throws IOException {
        var nachricht = new StringBuilder();
        for (String zeile = ein.readLine(); zeile != null; zeile = ein.readLine()) {
            if (abbruch == Stelle.INHALT) {
                return false;
            }
            if (zeile.equals(".")) {
                if (absage != Stelle.ANTWORT) {
                    angenommen.add(nachricht.toString());
                    danach.accept(nachricht.toString());
                }
                return antworte(aus, Stelle.ANTWORT, "250 Angenommen");
            }
            nachricht.append(zeile.startsWith(".") ? zeile.substring(1) : zeile).append("\n");
        }
        return false;
    }

    private boolean antworte(OutputStream aus, @Nullable Stelle stelle, String antwort) throws IOException {
        if (stelle != null && stelle == abbruch) {
            return false;
        }
        String text = stelle != null && stelle == absage ? absagetext : antwort;
        aus.write((text + "\r\n").getBytes(StandardCharsets.UTF_8));
        aus.flush();
        return true;
    }
}
