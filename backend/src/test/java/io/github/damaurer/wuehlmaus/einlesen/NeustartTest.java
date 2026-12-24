package io.github.damaurer.wuehlmaus.einlesen;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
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

        try (var backend = new ZweitesBackend(
                datenbank, ordner, Map.of("wuehlmaus.bestand.ordner", bestand.toString()), SPERRDAUER, RUHE, TAKT)) {
            BestandTest.warteBis(
                    () -> assertThat(anzahl("dokument")).as(backend::ausgabe).isGreaterThan(50));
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

    private long anzahl(String tabelle) {
        return Zugriff.alsDienst(() ->
                jdbc.sql("select count(*) from " + tabelle).query(Long.class).single());
    }
}
