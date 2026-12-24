package io.github.damaurer.wuehlmaus;

import java.io.IOException;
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
        };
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
