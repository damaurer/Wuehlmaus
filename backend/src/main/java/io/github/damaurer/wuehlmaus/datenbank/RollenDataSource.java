package io.github.damaurer.wuehlmaus.datenbank;

import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.jdbc.datasource.lookup.AbstractRoutingDataSource;

/** Gibt je nach {@link Zugriff} eine Verbindung der Personen- oder der Dienstrolle heraus. */
class RollenDataSource extends AbstractRoutingDataSource implements DisposableBean {

    private final HikariDataSource person;
    private final HikariDataSource dienst;

    RollenDataSource(HikariDataSource person, HikariDataSource dienst) {
        this.person = person;
        this.dienst = dienst;
        setTargetDataSources(Map.of(Zugriff.Rolle.PERSON, person, Zugriff.Rolle.DIENST, dienst));
    }

    @Override
    protected Object determineCurrentLookupKey() {
        return Zugriff.rolle();
    }

    @Override
    public Connection getConnection() throws SQLException {
        Connection verbindung = super.getConnection();
        if (Zugriff.rolle() == Zugriff.Rolle.PERSON) {
            try {
                setzePerson(verbindung, Zugriff.person());
            } catch (SQLException | RuntimeException e) {
                verbindung.close();
                throw e;
            }
        }
        return verbindung;
    }

    /** Läuft bei jeder Ausgabe, auch ohne Person: Im Pool steht sonst noch die vorige. */
    private static void setzePerson(Connection verbindung, UUID person) throws SQLException {
        try (var befehl = verbindung.prepareStatement("select set_config('wm.person', ?, false)")) {
            befehl.setString(1, person == null ? "" : person.toString());
            befehl.execute();
        }
    }

    @Override
    public void destroy() {
        person.close();
        dienst.close();
    }
}
