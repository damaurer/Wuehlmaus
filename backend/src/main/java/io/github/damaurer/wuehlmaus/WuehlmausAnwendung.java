package io.github.damaurer.wuehlmaus;

import io.github.damaurer.wuehlmaus.personen.Einrichtungsbefehl;
import io.github.damaurer.wuehlmaus.personen.Zugangsbefehl;
import io.github.damaurer.wuehlmaus.sicherung.Rueckspielbefehl;
import java.io.IOException;
import java.time.Clock;
import java.time.ZoneId;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class WuehlmausAnwendung {

    /** Startet das Backend oder führt den genannten Befehl aus, siehe docs/entwicklung.md. */
    public static void main(String[] args) throws IOException {
        switch (args.length > 0 ? args[0] : "") {
            case Zugangsbefehl.NAME -> System.exit(Zugangsbefehl.fuehreAus() ? 0 : 1);
            case Einrichtungsbefehl.NAME -> System.exit(Einrichtungsbefehl.fuehreAus() ? 0 : 1);
            case Rueckspielbefehl.NAME -> System.exit(Rueckspielbefehl.fuehreAus() ? 0 : 1);
            default -> SpringApplication.run(WuehlmausAnwendung.class, args);
        }
    }

    /** Für Fristen, damit Tests sie verstellen können. */
    @Bean
    Clock uhr(@Value("${wuehlmaus.zeitzone}") ZoneId zeitzone) {
        return Clock.system(zeitzone);
    }
}
