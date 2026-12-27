package io.github.damaurer.wuehlmaus.datenbank;

import javax.sql.DataSource;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** Für Befehle am Gerät, die neben dem laufenden Backend auf dieselbe Datenbank zugreifen. */
public final class Dienstverbindung {

    private Dienstverbindung() {}

    /** Mit den Angaben des Backends und den Rechten von {@code Zugriff.alsDienst}. */
    public static DataSource aus(Environment umgebung) {
        return new DriverManagerDataSource(
                umgebung.getRequiredProperty("spring.datasource.url"),
                DatenbankKonfiguration.DIENST,
                umgebung.getRequiredProperty("spring.datasource.password"));
    }
}
