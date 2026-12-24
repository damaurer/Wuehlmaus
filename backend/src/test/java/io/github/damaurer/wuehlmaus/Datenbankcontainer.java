package io.github.damaurer.wuehlmaus;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** PostgreSQL im Container, mit demselben Image wie im Betrieb. */
@TestConfiguration(proxyBeanMethods = false)
public class Datenbankcontainer {

    @Bean
    PostgreSQLContainer datenbank() throws IOException {
        return neu();
    }

    /** Ein weiterer, wie auf einem neuen Gerät. Starten und beenden muss ihn der Test. */
    public static PostgreSQLContainer neu() throws IOException {
        return new PostgreSQLContainer(DockerImageName.parse(imageImBetrieb()).asCompatibleSubstituteFor("postgres"))
                .withDatabaseName("wuehlmaus")
                .withUsername("wuehlmaus")
                .withPassword("nur'für-Tests");
    }

    @Bean
    DynamicPropertyRegistrar datenbankAdresse(PostgreSQLContainer datenbank) {
        return angaben -> {
            angaben.add("spring.datasource.url", datenbank::getJdbcUrl);
            angaben.add("spring.datasource.username", datenbank::getUsername);
            angaben.add("spring.datasource.password", datenbank::getPassword);
            angaben.add("wuehlmaus.sicherung.pg-dump", () -> programm(datenbank, "pg_dump"));
        };
    }

    /** Auf dem eigenen Rechner fehlen die Programme von PostgreSQL oder sind zu alt. Die im Container passen immer. */
    public static String programm(PostgreSQLContainer datenbank, String name) {
        try {
            Path skript = Files.createTempFile(name, ".sh");
            skript.toFile().deleteOnExit();
            Files.writeString(skript, """
                    #!/bin/sh
                    exec docker exec -i -e PGPASSWORD -e PGUSER -e PGDATABASE -e PGOPTIONS %s %s --host=localhost "$@"
                    """.formatted(datenbank.getContainerId(), name));
            skript.toFile().setExecutable(true);
            return skript.toString();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String imageImBetrieb() throws IOException {
        String dockerfile = Files.readString(Path.of("..", "deploy", "datenbank", "Dockerfile"));
        return Pattern.compile("FROM (pgvector/\\S+)")
                .matcher(dockerfile)
                .results()
                .findFirst()
                .orElseThrow()
                .group(1);
    }
}
