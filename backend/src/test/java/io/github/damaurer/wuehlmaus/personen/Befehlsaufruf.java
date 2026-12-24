package io.github.damaurer.wuehlmaus.personen;

import io.github.damaurer.wuehlmaus.WuehlmausAnwendung;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Was ein Befehl am Gerät geantwortet hat. Er läuft wie im Betrieb als eigener Prozess neben der Anwendung. */
public record Befehlsaufruf(int status, String ausgabe) {

    static Befehlsaufruf von(String name, String eingabe, PostgreSQLContainer datenbank)
            throws IOException, InterruptedException {
        return von(name, eingabe, datenbank, Map.of());
    }

    /** @param umgebung weitere Einstellungen, wie sie im Betrieb aus der compose.yaml kommen */
    public static Befehlsaufruf von(
            String name, String eingabe, PostgreSQLContainer datenbank, Map<String, String> umgebung)
            throws IOException, InterruptedException {
        var befehl = new ProcessBuilder(
                        Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                        "-Dstdout.encoding=UTF-8",
                        "-cp",
                        System.getProperty("java.class.path"),
                        WuehlmausAnwendung.class.getName(),
                        name)
                .redirectErrorStream(true);
        befehl.environment()
                .putAll(Map.of(
                        "SPRING_DATASOURCE_URL", datenbank.getJdbcUrl(),
                        "SPRING_DATASOURCE_USERNAME", datenbank.getUsername(),
                        "SPRING_DATASOURCE_PASSWORD", datenbank.getPassword()));
        befehl.environment().putAll(umgebung);
        Process prozess = befehl.start();
        try (var ein = prozess.getOutputStream()) {
            ein.write(eingabe.getBytes(StandardCharsets.UTF_8));
        }
        String ausgabe = new String(prozess.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        return new Befehlsaufruf(prozess.waitFor(), ausgabe);
    }
}
