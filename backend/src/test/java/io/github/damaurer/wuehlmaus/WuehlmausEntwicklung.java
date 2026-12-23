package io.github.damaurer.wuehlmaus;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;

/** Startet das Backend samt Wegwerf-Datenbank, -Schlüssel und -Ablage: {@code ./mvnw spring-boot:test-run}. */
public class WuehlmausEntwicklung {

    @TestConfiguration(proxyBeanMethods = false)
    static class Wegwerfschluessel {

        @Bean
        DynamicPropertyRegistrar hauptschluessel() throws IOException {
            byte[] schluessel = new byte[32];
            new SecureRandom().nextBytes(schluessel);
            Path datei = Files.createTempFile("wuehlmaus", null);
            datei.toFile().deleteOnExit();
            Files.writeString(datei, "1:" + Base64.getEncoder().encodeToString(schluessel));
            return angaben -> angaben.add("wuehlmaus.hauptschluessel", datei::toString);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Wegwerfablage {

        @Bean
        DynamicPropertyRegistrar ablage() throws IOException {
            Path ordner = Files.createTempDirectory("wuehlmaus-ablage");
            return angaben -> angaben.add("wuehlmaus.ablage", ordner::toString);
        }
    }

    public static void main(String[] args) {
        SpringApplication.from(WuehlmausAnwendung::main)
                .with(Datenbankcontainer.class, Wegwerfschluessel.class, Wegwerfablage.class)
                .run(args);
    }
}
