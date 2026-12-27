package io.github.damaurer.wuehlmaus.modelle;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Für Tests aller Module, ein LLM-Server zum Einstellen: Jede Eigenart echter Server lässt sich einzeln einschalten. */
public final class LlmAttrappe implements AutoCloseable {

    private static final JsonMapper JSON = new JsonMapper();
    private static final Pattern KENNWORT = Pattern.compile("Das Kennwort lautet (\\d+)");

    private final HttpServer server;

    /** Mit wie vielen Token die Attrappe umgehen kann, ein Token sind vier Zeichen. */
    volatile int kontext = 100_000;

    /** Kürzt zu lange Texte vorn, statt sie abzulehnen. */
    volatile boolean schneidetAb;

    volatile boolean nenntToken = true;
    volatile boolean kenntFormat = true;
    volatile boolean kenntFunktionen = true;
    volatile boolean kenntZusatzangaben = true;
    /** Ab so vielen Token übersieht das Modell den Anfang, obwohl der Server ihn gelesen hat. */
    volatile int unaufmerksamAb = Integer.MAX_VALUE;

    public volatile String modell = "probe";
    public volatile String schluessel;
    public volatile int fehlerBeimAntworten;
    /** Antwortet auf gar nichts, wie ein PC im Ruhezustand. */
    public volatile boolean schlaeft;
    /** Schickt jeden Aufruf mit 307 an diese Adresse weiter. */
    volatile URI weiterleitung;

    /** So viele Antworten in einem Stück hält sie zurück, wie ein LLM, das noch rechnet. */
    public final AtomicInteger bleibtHaengen = new AtomicInteger();
    /** Beendet das Schweigen. Erst beim Schreiben merkt der Server, ob das Backend noch da ist. */
    public final CountDownLatch haengendeSchreiben = new CountDownLatch(1);
    /** So viele davon hat das Backend getrennt. */
    public final AtomicInteger haengendeGetrennt = new AtomicInteger();

    /** Was sie auf die Frage nach der Einordnung eines Dokuments antwortet. */
    public volatile String einordnung = "Das weiß ich nicht.";
    /** Womit sie zuletzt danach gefragt wurde. */
    public volatile JsonNode letzteEinordnung;

    /** Was sie auf die Frage nach Fakten in einem Dokument antwortet. */
    public volatile String fakten = "{\"angaben\": []}";
    /** Womit sie danach gefragt wurde. */
    public final List<JsonNode> faktenAnfragen = new CopyOnWriteArrayList<>();

    /** Beschriftungen von Feldern eines Formulars, in denen es um jemand anderen geht. */
    public volatile Set<String> fremdeFelder = Set.of();
    /** Womit sie danach gefragt wurde. */
    public final List<JsonNode> formularanfragen = new CopyOnWriteArrayList<>();

    /** Was sie antwortet, wenn sie eine E-Mail beantworten soll. */
    public volatile String entwurf = "{\"saetze\": []}";
    /** Womit sie zuletzt danach gefragt wurde. */
    public volatile JsonNode letzterEntwurf;

    /** Die Teile einer fortlaufenden Antwort. */
    public volatile List<String> teile = List.of("Bereit.");
    /** So viele Teile darf eine fortlaufende Antwort noch schicken, vor weiteren wartet sie. */
    public final Semaphore freigabe = new Semaphore(1_000_000);
    /** Die fortlaufende Antwort endet nach ihren Teilen ohne Schluss. */
    public volatile boolean reisstAb;

    /** Was zuletzt für eine fortlaufende Antwort ankam. */
    public volatile JsonNode letzteAnfrage;
    /** So oft hat das Backend eine fortlaufende Antwort beendet, bevor sie fertig war. */
    public final AtomicInteger getrennt = new AtomicInteger();

    final List<String> anmeldungen = new CopyOnWriteArrayList<>();

    public LlmAttrappe() throws IOException {
        this(0);
    }

    public LlmAttrappe(int port) throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", this::antworte);
        server.start();
    }

    public int port() {
        return server.getAddress().getPort();
    }

    public URI adresse() {
        return URI.create("http://127.0.0.1:" + port() + "/v1");
    }

    @Override
    public void close() {
        server.stop(0);
    }

    private void antworte(HttpExchange aufruf) throws IOException {
        try (aufruf) {
            if (schlaeft) {
                return; // Schließt die Verbindung ohne ein Wort.
            }
            String anmeldung = aufruf.getRequestHeaders().getFirst("Authorization");
            anmeldungen.add(String.valueOf(anmeldung));
            if (schluessel != null && !("Bearer " + schluessel).equals(anmeldung)) {
                fehler(aufruf, 401);
                return;
            }
            if (weiterleitung != null) {
                String pfad = aufruf.getRequestURI().getPath().replaceFirst("^/v1", "");
                aufruf.getResponseHeaders().add("Location", weiterleitung + pfad);
                aufruf.sendResponseHeaders(307, -1);
                return;
            }
            switch (aufruf.getRequestURI().getPath()) {
                case "/v1/models" ->
                    sende(
                            aufruf,
                            200,
                            Map.of(
                                    "object",
                                    "list",
                                    "data",
                                    List.of(Map.of("id", modell, "object", "model", "created", 0, "owned_by", "x"))));
                case "/v1/chat/completions" -> chat(aufruf);
                default -> fehler(aufruf, 404);
            }
        }
    }

    private void chat(HttpExchange aufruf) throws IOException {
        JsonNode anfrage = JSON.readTree(aufruf.getRequestBody().readAllBytes());
        if (fehlerBeimAntworten != 0) {
            fehler(aufruf, fehlerBeimAntworten);
            return;
        }
        if (!anfrage.path("model").asString().equals(modell)) {
            fehler(aufruf, 404);
            return;
        }
        if (!kenntZusatzangaben && (anfrage.has("reasoning_effort") || anfrage.has("max_tokens"))) {
            fehler(aufruf, 400);
            return;
        }
        if (anfrage.path("stream").asBoolean()) {
            antworteFortlaufend(aufruf, anfrage);
            return;
        }
        if (bleibtHaengen.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
            haenge(aufruf);
            return;
        }
        String text = anfrage.path("messages").path(0).path("content").asString();
        int token = text.length() / 4;
        if (token > kontext) {
            if (!schneidetAb) {
                fehler(aufruf, 400);
                return;
            }
            text = text.substring(text.length() - kontext * 4);
            token = kontext;
        }
        Map<String, Object> nachricht =
                Map.of("role", "assistant", "content", inhalt(anfrage, token < unaufmerksamAb ? text : ""));
        if (kenntFunktionen && anfrage.has("tools")) {
            nachricht = Map.of(
                    "role",
                    "assistant",
                    "content",
                    "",
                    "tool_calls",
                    List.of(Map.of(
                            "id",
                            "1",
                            "type",
                            "function",
                            "function",
                            Map.of("name", "dokument_suchen", "arguments", "{\"nummer\": 4711}"))));
        }
        Map<String, Object> antwort = new java.util.HashMap<>(Map.of(
                "id",
                "1",
                "object",
                "chat.completion",
                "created",
                0,
                "model",
                modell,
                "choices",
                List.of(Map.of("index", 0, "finish_reason", "stop", "message", nachricht))));
        if (nenntToken) {
            antwort.put("usage", Map.of("prompt_tokens", token, "completion_tokens", 1, "total_tokens", token + 1));
        }
        sende(aufruf, 200, antwort);
    }

    private void haenge(HttpExchange aufruf) throws IOException {
        try {
            haengendeSchreiben.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        aufruf.getResponseHeaders().add("Content-Type", "application/json");
        try {
            aufruf.sendResponseHeaders(200, 0);
            while (true) {
                schicke(aufruf, " ");
                Thread.sleep(20);
            }
        } catch (IOException e) {
            haengendeGetrennt.incrementAndGet();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void antworteFortlaufend(HttpExchange aufruf, JsonNode anfrage) throws IOException {
        letzteAnfrage = anfrage;
        aufruf.getResponseHeaders().add("Content-Type", "text/event-stream");
        aufruf.sendResponseHeaders(200, 0);
        try {
            for (String teil : teile) {
                while (!freigabe.tryAcquire(20, TimeUnit.MILLISECONDS)) {
                    schicke(aufruf, ":\n\n");
                }
                schicke(aufruf, "data: " + JSON.writeValueAsString(stueck(Map.of("content", teil), null)) + "\n\n");
            }
            if (reisstAb) {
                throw new IllegalStateException("Abgerissen");
            }
            schicke(aufruf, "data: " + JSON.writeValueAsString(stueck(Map.of(), "stop")) + "\n\ndata: [DONE]\n\n");
        } catch (IOException e) {
            getrennt.incrementAndGet();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private Map<String, Object> stueck(Map<String, Object> neu, String ende) {
        Map<String, Object> wahl = new java.util.HashMap<>(Map.of("index", 0, "delta", neu));
        wahl.put("finish_reason", ende);
        return Map.of(
                "id", "1", "object", "chat.completion.chunk", "created", 0, "model", modell, "choices", List.of(wahl));
    }

    private static void schicke(HttpExchange aufruf, String text) throws IOException {
        aufruf.getResponseBody().write(text.getBytes(StandardCharsets.UTF_8));
        aufruf.getResponseBody().flush();
    }

    private String inhalt(JsonNode anfrage, String text) {
        if (anfrage.path("response_format").toString().contains("kategorie")) {
            letzteEinordnung = anfrage;
            return einordnung;
        }
        if (anfrage.path("response_format").toString().contains("bezeichnung")) {
            faktenAnfragen.add(anfrage);
            return fakten;
        }
        if (anfrage.path("response_format").toString().contains("saetze")) {
            letzterEntwurf = anfrage;
            return entwurf;
        }
        if (anfrage.path("response_format").toString().contains("Feld ")) {
            formularanfragen.add(anfrage);
            Map<String, String> antwort = new LinkedHashMap<>();
            anfrage.path("response_format")
                    .findValue("properties")
                    .propertyNames()
                    .forEach(feld -> antwort.put(
                            feld,
                            fremdeFelder.contains(feld.replaceFirst("^Feld \\d+: ", ""))
                                    ? "jemand anderes"
                                    : "Person selbst"));
            return JSON.writeValueAsString(antwort);
        }
        if (anfrage.has("response_format") && kenntFormat) {
            return "{\"brief_datum\": \"2025-11-03\", \"brief_betrag\": 487.36}";
        }
        Matcher kennwort = KENNWORT.matcher(text);
        return kennwort.find() ? kennwort.group(1) : "Bereit, vom 3. November.";
    }

    private static void fehler(HttpExchange aufruf, int status) throws IOException {
        sende(aufruf, status, Map.of("error", Map.of("message", "abgelehnt")));
    }

    private static void sende(HttpExchange aufruf, int status, Object inhalt) throws IOException {
        byte[] bytes = JSON.writeValueAsString(inhalt).getBytes(StandardCharsets.UTF_8);
        aufruf.getResponseHeaders().add("Content-Type", "application/json");
        aufruf.sendResponseHeaders(status, bytes.length);
        aufruf.getResponseBody().write(bytes);
    }
}
