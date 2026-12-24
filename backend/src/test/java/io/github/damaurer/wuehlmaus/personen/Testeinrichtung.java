package io.github.damaurer.wuehlmaus.personen;

import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Für Tests und beim Entwickeln, wo der Befehl am Gerät die Wegwerf-Datenbank nicht kennt. */
public final class Testeinrichtung {

    private Testeinrichtung() {}

    /** Solange es kein Konto gibt. */
    public static String code(JdbcClient jdbc) {
        return Zugriff.alsDienst(() -> Einrichtungsbefehl.neuerCode(jdbc)).orElseThrow();
    }
}
