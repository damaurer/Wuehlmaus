package io.github.damaurer.wuehlmaus;

import org.springframework.boot.SpringApplication;

/** Startet das Backend samt Wegwerf-Datenbank: {@code ./mvnw spring-boot:test-run}. */
public class WuehlmausEntwicklung {

    public static void main(String[] args) {
        SpringApplication.from(WuehlmausAnwendung::main)
                .with(Datenbankcontainer.class)
                .run(args);
    }
}
