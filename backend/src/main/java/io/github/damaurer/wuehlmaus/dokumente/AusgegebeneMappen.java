package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.ablage.Pruefsumme;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Notfallmappen, die jemand heruntergeladen hat. Auf keinem Weg wird aus einer wieder ein Dokument, denn das läge danach
 * für alle lesbar im offenen Archiv.
 */
@Component
public class AusgegebeneMappen {

    private final JdbcClient jdbc;

    AusgegebeneMappen(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Muss feststehen, bevor die Mappe das Backend verlässt. Wechselt selbst zu {@code Zugriff.alsDienst}. */
    public void merke(Pruefsumme inhalt) {
        Zugriff.alsDienst(() -> jdbc.sql(
                        "insert into ausgegebene_mappe (sha256) values (decode(?, 'hex')) on conflict do nothing")
                .param(inhalt.sha256())
                .update());
    }

    /** Nur mit {@code Zugriff.alsDienst}. */
    public boolean enthalten(Pruefsumme inhalt) {
        return jdbc.sql("select exists (select from ausgegebene_mappe where sha256 = decode(?, 'hex'))")
                .param(inhalt.sha256())
                .query(Boolean.class)
                .single();
    }
}
