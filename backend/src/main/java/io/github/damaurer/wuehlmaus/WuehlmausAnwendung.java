package io.github.damaurer.wuehlmaus;

import io.github.damaurer.wuehlmaus.personen.Zugangsbefehl;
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
        if (args.length > 0 && args[0].equals(Zugangsbefehl.NAME)) {
            System.exit(Zugangsbefehl.fuehreAus() ? 0 : 1);
        }
        SpringApplication.run(WuehlmausAnwendung.class, args);
    }

    /** Für Fristen, damit Tests sie verstellen können. */
    @Bean
    Clock uhr(@Value("${wuehlmaus.zeitzone}") ZoneId zeitzone) {
        return Clock.system(zeitzone);
    }
}
