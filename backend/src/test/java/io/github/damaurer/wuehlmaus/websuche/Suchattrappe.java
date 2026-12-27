package io.github.damaurer.wuehlmaus.websuche;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Antwortet statt eines Suchdienstes und merkt sich, was bei ihm ankommt. */
public final class Suchattrappe implements AutoCloseable {

    private final HttpServer server;

    /** Adressen samt Suchtext */
    public final List<URI> anfragen = new CopyOnWriteArrayList<>();

    final List<String> schluessel = new CopyOnWriteArrayList<>();
    volatile int status = 200;
    volatile String antwort = "{\"results\": []}";

    public Suchattrappe() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", austausch -> {
            anfragen.add(austausch.getRequestURI());
            schluessel.add(String.valueOf(austausch.getRequestHeaders().getFirst("X-Subscription-Token")));
            byte[] inhalt = antwort.getBytes(StandardCharsets.UTF_8);
            austausch.getResponseHeaders().add("Location", "/umgeleitet");
            austausch.sendResponseHeaders(status, inhalt.length);
            austausch.getResponseBody().write(inhalt);
            austausch.close();
        });
        server.start();
    }

    public String adresse() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
