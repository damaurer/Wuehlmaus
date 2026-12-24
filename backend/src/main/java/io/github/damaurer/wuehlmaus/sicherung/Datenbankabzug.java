package io.github.damaurer.wuehlmaus.sicherung;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.stereotype.Component;

/** Schreibt den Inhalt der Datenbank mit {@code pg_dump}, so wie ihn {@code pg_restore} wieder einliest. */
@Component
class Datenbankabzug {

    /** {@code pg_dump} selbst ist gescheitert, nicht das Schreiben ans Ziel. */
    static final class Fehlgeschlagen extends IOException {

        private Fehlgeschlagen(String meldung, Throwable ursache) {
            super(meldung, ursache);
        }
    }

    private static final Logger LOG = LoggerFactory.getLogger(Datenbankabzug.class);
    private static final int HOECHSTENS_FEHLERTEXT = 2_000;

    private final String programm;
    private final Map<String, String> umgebung;

    /** Als Besitzer der Datenbank, die anderen Rollen dürfen nicht alles lesen. */
    Datenbankabzug(@Value("${wuehlmaus.sicherung.pg-dump}") String programm, DataSourceProperties besitzer) {
        this.programm = programm;
        URI adresse = URI.create(besitzer.determineUrl().substring("jdbc:".length()));
        // Als Umgebung, denn die Befehlszeile eines Prozesses können andere sehen.
        this.umgebung = Map.of(
                "PGHOST", adresse.getHost(),
                "PGPORT", String.valueOf(adresse.getPort() < 0 ? 5432 : adresse.getPort()),
                "PGDATABASE", adresse.getPath().substring(1),
                "PGUSER", besitzer.determineUsername(),
                "PGPASSWORD", besitzer.determinePassword());
    }

    /** @param stand Name eines Snapshots, dessen Transaktion bis zum Ende offen bleiben muss */
    void schreibe(String stand, OutputStream ziel) throws IOException, InterruptedException {
        ProcessBuilder befehl =
                new ProcessBuilder(List.of(programm, "--format=custom", "--no-password", "--snapshot=" + stand));
        befehl.environment().putAll(umgebung);
        Process prozess;
        try {
            prozess = befehl.start();
        } catch (IOException e) {
            throw new Fehlgeschlagen("pg_dump lässt sich nicht starten", e);
        }
        try {
            prozess.getOutputStream().close();
            CompletableFuture<String> fehlertext = new CompletableFuture<>();
            Thread.ofVirtual().start(() -> fehlertext.complete(lies(prozess.getErrorStream())));
            prozess.getInputStream().transferTo(ziel);
            int ergebnis = prozess.waitFor();
            if (ergebnis != 0) {
                // pg_dump nennt darin Tabellen und Verbindungen, aber keine Werte.
                LOG.error("pg_dump endete mit {}: {}", ergebnis, fehlertext.join());
                throw new Fehlgeschlagen("pg_dump ist gescheitert", null);
            }
        } finally {
            prozess.destroyForcibly();
        }
    }

    private static String lies(InputStream fehler) {
        try (fehler) {
            String anfang = new String(fehler.readNBytes(HOECHSTENS_FEHLERTEXT), StandardCharsets.UTF_8).strip();
            fehler.transferTo(OutputStream.nullOutputStream());
            return anfang;
        } catch (IOException e) {
            return "";
        }
    }
}
