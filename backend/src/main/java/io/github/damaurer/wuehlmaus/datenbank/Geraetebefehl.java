package io.github.damaurer.wuehlmaus.datenbank;

import java.io.IOException;
import javax.sql.DataSource;
import org.springframework.boot.Banner;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;

/**
 * Was Befehle am Gerät gemeinsam haben.
 *
 * <p>Sie laufen als eigener Prozess und sind absichtlich keine Komponenten der
 * Anwendung. So führt weder eine Adresse noch der Chat zu ihnen. Wer sie ausführen kann, könnte auch
 * die Datenbank selbst ändern.
 */
public final class Geraetebefehl {

    public interface Arbeit {

        /** @return ob der Befehl erreicht hat, wozu er da ist */
        boolean tue(DataSource datenbank) throws IOException;
    }

    public interface ArbeitMitAngaben {

        /** @return ob der Befehl erreicht hat, wozu er da ist */
        boolean tue(Environment angaben) throws IOException;
    }

    private Geraetebefehl() {}

    /** Neben dem laufenden Backend, mit den Rechten von {@code Zugriff.alsDienst}. */
    public static boolean fuehreAus(Arbeit arbeit) throws IOException {
        try {
            return mitAngaben(angaben -> arbeit.tue(Dienstverbindung.aus(angaben)));
        } catch (DataAccessException | TransactionException e) {
            System.err.println("Die Datenbank antwortet nicht wie erwartet. Es ist nichts geändert.");
            System.err.println("Prüfe mit \"docker compose ps\", ob Datenbank und Backend laufen.");
            return false;
        }
    }

    /** Nur mit den Angaben aus application.yaml und Umgebung. Von der Anwendung selbst startet nichts. */
    public static boolean mitAngaben(ArbeitMitAngaben arbeit) throws IOException {
        try (var kontext = new SpringApplicationBuilder(Geraetebefehl.class)
                .web(WebApplicationType.NONE)
                .bannerMode(Banner.Mode.OFF)
                .logStartupInfo(false)
                .lazyInitialization(true)
                .properties("logging.level.root=warn")
                .run()) {
            return arbeit.tue(kontext.getEnvironment());
        }
    }
}
