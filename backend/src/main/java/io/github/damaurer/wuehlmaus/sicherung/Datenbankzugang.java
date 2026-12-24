package io.github.damaurer.wuehlmaus.sicherung;

import java.net.URI;
import java.util.Map;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** Verbindung als Besitzer der Datenbank, für die Programme von PostgreSQL und für Befehle am Gerät. */
record Datenbankzugang(String rechner, int port, String name, String benutzer, String passwort) {

    /** @param adresse beginnt mit {@code jdbc:postgresql://} */
    static Datenbankzugang aus(String adresse, String benutzer, String passwort) {
        URI ohneJdbc = URI.create(adresse.substring("jdbc:".length()));
        return new Datenbankzugang(
                ohneJdbc.getHost(),
                ohneJdbc.getPort() < 0 ? 5432 : ohneJdbc.getPort(),
                ohneJdbc.getPath().substring(1),
                benutzer,
                passwort);
    }

    /** Eine andere Datenbank auf demselben Server. */
    Datenbankzugang zu(String andere) {
        return new Datenbankzugang(rechner, port, andere, benutzer, passwort);
    }

    /** Als Umgebung, denn die Befehlszeile eines Prozesses können andere sehen. */
    Map<String, String> umgebung() {
        return Map.of(
                "PGHOST", rechner,
                "PGPORT", String.valueOf(port),
                "PGDATABASE", name,
                "PGUSER", benutzer,
                "PGPASSWORD", passwort);
    }

    /** Jeder Zugriff bekommt eine eigene Verbindung, danach ist keine mehr offen. */
    DataSource quelle() {
        return new DriverManagerDataSource(
                "jdbc:postgresql://%s:%d/%s".formatted(rechner, port, name), benutzer, passwort);
    }

    @Override
    public String toString() {
        return "Datenbankzugang[" + rechner + ":" + port + "/" + name + "]";
    }
}
