package io.github.damaurer.wuehlmaus.auftraege;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.WuehlmausAnwendung;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Beendet ein zweites Backend mitten in einem Auftrag gewaltsam, wie bei einem Stromausfall. */
@SpringBootTest(properties = AbsturzTest.SPERRDAUER)
@Import({Datenbankcontainer.class, AbsturzTest.Haengenbleiber.class})
class AbsturzTest {

    static final String SPERRDAUER = "wuehlmaus.auftraege.sperrdauer=2s";

    /** Bleibt beim ersten Mal hängen und gelingt danach. Woran es das erkennt, ist die Datei. */
    @TestConfiguration(proxyBeanMethods = false)
    static class Haengenbleiber {

        @Bean
        Auftragsart absturz(JdbcClient jdbc) {
            return new Auftragsart() {

                @Override
                public String name() {
                    return "absturz";
                }

                @Override
                public Text bezeichnung() {
                    return Text.von("auftrag.art.unbekannt");
                }

                @Override
                public Abschluss fuehreAus(Auftrag auftrag) throws Exception {
                    Path begonnen = Path.of(auftrag.angaben().get("datei"));
                    if (Files.notExists(begonnen)) {
                        Files.createFile(begonnen);
                        Thread.sleep(Duration.ofHours(1));
                    }
                    return () -> jdbc.sql("insert into protokoll (art) values ('absturz')")
                            .update();
                }
            };
        }
    }

    /** Das Backend, das abstürzt, in einer eigenen JVM. */
    static class ZweitesBackend {

        public static void main(String[] args) {
            SpringApplication.from(WuehlmausAnwendung::main)
                    .with(Haengenbleiber.class)
                    .run(args);
        }
    }

    @Autowired
    private Auftraege auftraege;

    @Autowired
    private Arbeiter arbeiter;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PostgreSQLContainer datenbank;

    @TempDir
    private Path ordner;

    @Test
    void nachDemNeustartLaeuftDerAuftragGenauEinmalZuEnde() throws Exception {
        arbeiter.stop();
        Path begonnen = ordner.resolve("begonnen");
        Zugriff.alsDienst(() ->
                auftraege.stelleEin(NeuerAuftrag.fuer("absturz").mitAngaben(Map.of("datei", begonnen.toString()))));

        Process backend = starteZweitesBackend();
        try {
            AuftraegeTest.warteBis(() -> Files.exists(begonnen) || !backend.isAlive());
            assertThat(begonnen)
                    .as(() -> "Ausgabe des zweiten Backends: " + ausgabe())
                    .exists();
        } finally {
            backend.destroyForcibly().waitFor(10, TimeUnit.SECONDS);
        }
        assertThat(zustand()).isEqualTo("laeuft");
        assertThat(wirkungen()).isZero();

        arbeiter.start();

        AuftraegeTest.warteBis(() -> zustand().equals("fertig"));
        Thread.sleep(Duration.ofSeconds(3)); // länger als die Sperrdauer: Es darf kein zweites Mal beginnen
        assertThat(wirkungen()).isEqualTo(1);
        assertThat(zustand()).isEqualTo("fertig");
    }

    private Process starteZweitesBackend() throws Exception {
        // Über eine Datei, denn Umlaute im Passwort überstehen Aufruf und Umgebung nicht überall.
        Properties zugang = new Properties();
        zugang.put("spring.datasource.url", datenbank.getJdbcUrl());
        zugang.put("spring.datasource.username", datenbank.getUsername());
        zugang.put("spring.datasource.password", datenbank.getPassword());
        Path datei = ordner.resolve("zugang.properties");
        try (OutputStream ziel = Files.newOutputStream(datei)) {
            zugang.store(ziel, null);
        }
        return new ProcessBuilder(
                        Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                        "-cp",
                        System.getProperty("java.class.path"),
                        ZweitesBackend.class.getName(),
                        "--server.port=0",
                        "--spring.config.additional-location=" + datei.toUri(),
                        "--" + SPERRDAUER)
                .redirectErrorStream(true)
                .redirectOutput(ordner.resolve("ausgabe").toFile())
                .start();
    }

    private String ausgabe() {
        try {
            return Files.readString(ordner.resolve("ausgabe"));
        } catch (IOException e) {
            return e.toString();
        }
    }

    private String zustand() {
        return Zugriff.alsDienst(() -> jdbc.sql("select zustand from auftrag where art = 'absturz'")
                .query(String.class)
                .single());
    }

    private long wirkungen() {
        return Zugriff.alsDienst(() -> jdbc.sql("select count(*) from protokoll where art = 'absturz'")
                .query(Long.class)
                .single());
    }
}
