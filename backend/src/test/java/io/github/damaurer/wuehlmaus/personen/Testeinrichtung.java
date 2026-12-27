package io.github.damaurer.wuehlmaus.personen;

import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import java.util.stream.Stream;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Für Tests und beim Entwickeln, wo der Befehl am Gerät die Wegwerf-Datenbank nicht kennt. */
public final class Testeinrichtung {

    private Testeinrichtung() {}

    /** Solange es kein Konto gibt. */
    public static String code(JdbcClient jdbc) {
        return Zugriff.alsDienst(() -> Einrichtungsbefehl.neuerCode(jdbc)).orElseThrow();
    }

    /**
     * Leert die Konten und alles, was an ihnen hängt, dazu die weiteren Tabellen. Als Besitzer der Datenbank, denn
     * Protokolleinträge löscht die Anwendung nie.
     *
     * <p>Zuerst sperrt es die Dokumente: Die täglichen Aufgaben laufen nach dem Start im Hintergrund, ändern erst
     * Dokumente und schreiben dann ins Protokoll. Andersherum würden sich beide gegenseitig blockieren.
     */
    public static void leereKonten(PostgreSQLContainer datenbank, String... weitere) {
        String tabellen = String.join(
                ", ", Stream.concat(Stream.of("person"), Stream.of(weitere)).toList());
        JdbcClient.create(new DriverManagerDataSource(
                        datenbank.getJdbcUrl(), datenbank.getUsername(), datenbank.getPassword()))
                .sql("do $$ begin lock table dokument; truncate " + tabellen + " cascade; end $$")
                .update();
    }
}
