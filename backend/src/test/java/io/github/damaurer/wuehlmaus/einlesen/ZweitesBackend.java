package io.github.damaurer.wuehlmaus.einlesen;

import io.github.damaurer.wuehlmaus.WuehlmausAnwendung;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Ein eigener Prozess an derselben Datenbank, der sich mitten in der Arbeit gewaltsam beenden lässt. */
final class ZweitesBackend implements AutoCloseable {

    private final Process prozess;
    private final Path ausgabe;

    /**
     * @param ordner für Zugangsdaten und Ausgabe
     * @param pfade Einstellungen, in denen Umlaute vorkommen können
     */
    ZweitesBackend(PostgreSQLContainer datenbank, Path ordner, Map<String, String> pfade, String... einstellungen)
            throws IOException {
        ausgabe = ordner.resolve("ausgabe");
        // Über eine Datei, denn Umlaute im Passwort überstehen Aufruf und Umgebung nicht überall.
        Properties angaben = new Properties();
        angaben.put("spring.datasource.url", datenbank.getJdbcUrl());
        angaben.put("spring.datasource.username", datenbank.getUsername());
        angaben.put("spring.datasource.password", datenbank.getPassword());
        angaben.putAll(pfade);
        Path datei = ordner.resolve("zugang.properties");
        try (OutputStream ziel = Files.newOutputStream(datei)) {
            angaben.store(ziel, null);
        }
        List<String> aufruf = new ArrayList<>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp",
                System.getProperty("java.class.path"),
                WuehlmausAnwendung.class.getName(),
                "--server.port=0",
                "--spring.config.additional-location=" + datei.toUri()));
        for (String einstellung : einstellungen) {
            aufruf.add("--" + einstellung);
        }
        prozess = new ProcessBuilder(aufruf)
                .redirectErrorStream(true)
                .redirectOutput(ausgabe.toFile())
                .start();
    }

    String ausgabe() {
        try {
            return "Ausgabe des zweiten Backends: " + Files.readString(ausgabe);
        } catch (IOException e) {
            return e.toString();
        }
    }

    /** Ohne Gelegenheit, noch etwas fertig zu machen. */
    @Override
    public void close() throws InterruptedException {
        prozess.destroyForcibly().waitFor(10, TimeUnit.SECONDS);
    }
}
