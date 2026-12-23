package io.github.damaurer.wuehlmaus.suche;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.DoubleStream;
import tools.jackson.databind.json.JsonMapper;

/**
 * Ein eingebautes Modell zum Einstellen. Gleicher Text und gleiches Modell ergeben denselben Vektor,
 * mit der Bedeutung hat er aber nur bei aufgezeichneten Texten etwas zu tun.
 */
final class ModellAttrappe implements AutoCloseable {

    private static final JsonMapper JSON = new JsonMapper();

    private final HttpServer server;

    volatile String modell = "probe-1";
    volatile int werte = 1024;
    volatile boolean laedtNoch;
    /** Texte mit diesem Wort lehnt es ab. */
    volatile String abgelehnt = "unverdaulich";

    /** Welche Texte einen vorgegebenen Vektor haben. */
    volatile Function<String, Optional<double[]>> aufgezeichnet = text -> Optional.empty();

    final AtomicInteger berechnet = new AtomicInteger();

    ModellAttrappe() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/v1/models", aufruf -> antworte(aufruf, 200, Map.of("data", List.of(modell()))));
        server.createContext("/v1/embeddings", this::berechne);
        server.start();
    }

    String adresse() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
    }

    @Override
    public void close() {
        server.stop(0);
    }

    private Map<String, Object> modell() {
        return Map.of("id", modell, "object", "model", "created", 0, "owned_by", "probe");
    }

    private void berechne(HttpExchange aufruf) throws IOException {
        String text = JSON.readTree(aufruf.getRequestBody()).get("input").asString();
        if (text.contains(abgelehnt) || text.length() > 2048) {
            antworte(aufruf, 400, Map.of("error", Map.of("message", "zu lang")));
            return;
        }
        berechnet.incrementAndGet();
        double[] vektor = aufgezeichnet
                .apply(text)
                .orElseGet(() ->
                        new Random((modell + text).hashCode()).doubles(werte).toArray());
        antworte(
                aufruf,
                200,
                Map.of(
                        "object",
                        "list",
                        "model",
                        "egal",
                        "usage",
                        Map.of("prompt_tokens", 1, "total_tokens", 1),
                        "data",
                        List.of(Map.of(
                                "object",
                                "embedding",
                                "index",
                                0,
                                "embedding",
                                DoubleStream.of(vektor).boxed().toList()))));
    }

    private void antworte(HttpExchange aufruf, int status, Object inhalt) throws IOException {
        try (aufruf) {
            byte[] antwort = JSON.writeValueAsBytes(inhalt);
            aufruf.getResponseHeaders().add("Content-Type", "application/json");
            aufruf.sendResponseHeaders(laedtNoch ? 503 : status, antwort.length);
            aufruf.getResponseBody().write(antwort);
        }
    }
}
