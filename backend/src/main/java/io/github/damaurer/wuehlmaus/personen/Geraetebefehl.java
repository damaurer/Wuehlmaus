package io.github.damaurer.wuehlmaus.personen;

import io.github.damaurer.wuehlmaus.datenbank.Dienstverbindung;
import java.io.IOException;
import java.security.SecureRandom;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import javax.sql.DataSource;
import org.springframework.boot.Banner;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;

/**
 * Was Befehle am Gerät gemeinsam haben.
 *
 * <p>Sie laufen als eigener Prozess neben dem Backend und sind absichtlich keine Komponenten der
 * Anwendung. So führt weder eine Adresse noch der Chat zu ihnen. Wer sie ausführen kann, könnte auch
 * die Datenbank selbst ändern.
 */
final class Geraetebefehl {

    private static final SecureRandom ZUFALL = new SecureRandom();
    /** Ohne Zeichen, die sich beim Abtippen verwechseln lassen. */
    private static final String ZEICHEN = "abcdefghjkmnpqrstuvwxyz23456789";

    interface Arbeit {

        /** @return ob der Befehl erreicht hat, wozu er da ist */
        boolean tue(DataSource datenbank) throws IOException;
    }

    private Geraetebefehl() {}

    static boolean fuehreAus(Arbeit arbeit) throws IOException {
        // Nur für die Angaben aus application.yaml und Umgebung. Von der Anwendung selbst startet nichts.
        try (var kontext = new SpringApplicationBuilder(Geraetebefehl.class)
                .web(WebApplicationType.NONE)
                .bannerMode(Banner.Mode.OFF)
                .logStartupInfo(false)
                .lazyInitialization(true)
                .properties("logging.level.root=warn")
                .run()) {
            return arbeit.tue(Dienstverbindung.aus(kontext.getEnvironment()));
        } catch (DataAccessException | TransactionException e) {
            System.err.println("Die Datenbank antwortet nicht wie erwartet. Es ist nichts geändert.");
            System.err.println("Prüfe mit \"docker compose ps\", ob Datenbank und Backend laufen.");
            return false;
        }
    }

    /** Zum Abtippen: vier Gruppen zu vier Zeichen, das sind knapp 80 Bit. */
    static String zufaelligesGeheimnis() {
        return IntStream.range(0, 4)
                .mapToObj(gruppe -> ZUFALL.ints(4, 0, ZEICHEN.length())
                        .mapToObj(i -> String.valueOf(ZEICHEN.charAt(i)))
                        .collect(Collectors.joining()))
                .collect(Collectors.joining("-"));
    }
}
