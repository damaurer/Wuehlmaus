package io.github.damaurer.wuehlmaus.einlesen;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.WuehlmausAnwendung;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Beendet ein zweites Backend mitten im Einlesen gewaltsam. Danach macht dieses hier weiter. */
@SpringBootTest(
        properties = {NeustartTest.SPERRDAUER, NeustartTest.RUHE, NeustartTest.TAKT, "wuehlmaus.bestand.durchsicht=1s"})
@Import(Datenbankcontainer.class)
class NeustartTest {

    static final String SPERRDAUER = "wuehlmaus.auftraege.sperrdauer=2s";
    static final String RUHE = "wuehlmaus.bestand.ruhe=0s";
    static final String TAKT = "wuehlmaus.bestand.takt=100ms";

    private static final int ANZAHL = 1_500;

    @TempDir
    private static Path ordner;

    private static Path bestand;

    @DynamicPropertySource
    static void bestand(DynamicPropertyRegistry angaben) {
        angaben.add("wuehlmaus.bestand.ordner", () -> ordner.resolve("bestand").toString());
    }

    @BeforeAll
    static void legeDateienAn() throws IOException {
        bestand = Files.createDirectories(ordner.resolve("bestand"));
        for (int i = 0; i < ANZAHL; i++) {
            Path unterordner = Files.createDirectories(bestand.resolve("Ordner " + i % 30));
            Files.writeString(unterordner.resolve("Datei " + i + ".txt"), "Inhalt " + i);
        }
    }

    @Autowired
    private Bestandsueberwachung ueberwachung;

    @Autowired
    @Qualifier("arbeiter")
    private SmartLifecycle arbeiter;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PostgreSQLContainer datenbank;

    @Test
    void nachDemNeustartFehltNichtsUndNichtsIstDoppelt() throws Exception {
        ueberwachung.stop();
        arbeiter.stop();
        Zugriff.alsDienst(() -> jdbc.sql("""
                        insert into person (anmeldename, name, passwort_hash, rolle)
                        values ('erika', 'Erika', 'hash', 'verwalter')
                        """).update());

        Process backend = starteZweitesBackend();
        try {
            BestandTest.warteBis(() -> assertThat(anzahl("dokument"))
                    .as(() -> "Ausgabe des zweiten Backends: " + ausgabe())
                    .isGreaterThan(50));
        } finally {
            backend.destroyForcibly().waitFor(10, TimeUnit.SECONDS);
        }
        assertThat(anzahl("dokument")).as("Der Abbruch kam zu spät").isLessThan(ANZAHL);

        arbeiter.start();
        ueberwachung.start();

        BestandTest.warteBis(() -> assertThat(anzahl("datei")).isEqualTo(ANZAHL));
        BestandTest.warteBis(() -> assertThat(anzahl("fund")).isZero());
        for (String tabelle : List.of("dokument", "datei", "herkunft")) {
            assertThat(anzahl(tabelle)).as(tabelle).isEqualTo(ANZAHL);
        }
    }

    private Process starteZweitesBackend() throws Exception {
        // Über eine Datei, denn Umlaute im Passwort überstehen Aufruf und Umgebung nicht überall.
        Properties angaben = new Properties();
        angaben.put("spring.datasource.url", datenbank.getJdbcUrl());
        angaben.put("spring.datasource.username", datenbank.getUsername());
        angaben.put("spring.datasource.password", datenbank.getPassword());
        angaben.put("wuehlmaus.bestand.ordner", bestand.toString());
        Path datei = ordner.resolve("zugang.properties");
        try (OutputStream ziel = Files.newOutputStream(datei)) {
            angaben.store(ziel, null);
        }
        return new ProcessBuilder(
                        Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                        "-cp",
                        System.getProperty("java.class.path"),
                        WuehlmausAnwendung.class.getName(),
                        "--server.port=0",
                        "--spring.config.additional-location=" + datei.toUri(),
                        "--" + SPERRDAUER,
                        "--" + RUHE,
                        "--" + TAKT)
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

    private long anzahl(String tabelle) {
        return Zugriff.alsDienst(() ->
                jdbc.sql("select count(*) from " + tabelle).query(Long.class).single());
    }
}
