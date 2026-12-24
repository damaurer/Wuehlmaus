package io.github.damaurer.wuehlmaus;

import java.time.Clock;
import java.time.ZoneId;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class WuehlmausAnwendung {

    public static void main(String[] args) {
        SpringApplication.run(WuehlmausAnwendung.class, args);
    }

    /** Für Fristen, damit Tests sie verstellen können. */
    @Bean
    Clock uhr(@Value("${wuehlmaus.zeitzone}") ZoneId zeitzone) {
        return Clock.system(zeitzone);
    }
}
