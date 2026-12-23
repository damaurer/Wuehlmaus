package io.github.damaurer.wuehlmaus.datenbank;

import com.zaxxer.hikari.HikariDataSource;
import java.util.List;
import javax.sql.DataSource;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.data.jdbc.core.convert.JdbcCustomConversions;
import org.springframework.data.jdbc.core.dialect.JdbcDialect;
import org.springframework.jdbc.core.simple.JdbcClient;

@Configuration(proxyBeanMethods = false)
class DatenbankKonfiguration {

    private static final String PERSON = "wm_person";
    private static final String DIENST = "wm_dienst";

    @Bean
    DataSource dataSource(DataSourceProperties besitzer, Environment umgebung) {
        return new RollenDataSource(pool(besitzer, PERSON, umgebung), pool(besitzer, DIENST, umgebung));
    }

    private static HikariDataSource pool(DataSourceProperties besitzer, String rolle, Environment umgebung) {
        HikariDataSource pool = besitzer.initializeDataSourceBuilder()
                .type(HikariDataSource.class)
                .username(rolle)
                .build();
        Binder.get(umgebung).bind("spring.datasource.hikari", Bindable.ofInstance(pool));
        pool.setPoolName(rolle);
        return pool;
    }

    /** Beide Rollen bekommen das Passwort des Besitzers, so bleibt es bei einem in der .env. */
    @Bean
    FlywayMigrationStrategy migration(DataSourceProperties besitzer) {
        return flyway -> {
            flyway.migrate();
            JdbcClient jdbc = JdbcClient.create(flyway.getConfiguration().getDataSource());
            for (String rolle : List.of(PERSON, DIENST)) {
                String befehl = jdbc.sql("select format('alter role %I password %L', ?, ?)")
                        .params(rolle, besitzer.determinePassword())
                        .query(String.class)
                        .single();
                jdbc.sql(befehl).update();
            }
        };
    }

    @Bean
    JdbcCustomConversions jdbcCustomConversions(JdbcDialect dialekt) {
        return JdbcCustomConversions.of(dialekt, List.of(new EnumAlsText(), new TextAlsEnum()));
    }
}
