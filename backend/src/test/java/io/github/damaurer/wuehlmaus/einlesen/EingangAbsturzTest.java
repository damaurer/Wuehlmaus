package io.github.damaurer.wuehlmaus.einlesen;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Zuordnungen;
import io.github.damaurer.wuehlmaus.dokumente.Zuordnungen.Vorschlag;
import io.github.damaurer.wuehlmaus.dokumente.Zuordnungen.Ziel;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Beendet ein zweites Backend mehrmals gewaltsam, während es Dateien aus dem Eingang ins Archiv bringt. Was
 * nach einem Abbruch an einer bestimmten Stelle geschieht, zeigt {@link EingangTest}.
 */
@SpringBootTest(properties = {EingangAbsturzTest.SPERRDAUER, EingangAbsturzTest.RUHE, EingangAbsturzTest.TAKT})
@Import(Datenbankcontainer.class)
@DirtiesContext // Sonst legt die Überwachung den Ordner "Eingang" wieder an, während JUnit aufräumt.
class EingangAbsturzTest {

    static final String SPERRDAUER = "wuehlmaus.auftraege.sperrdauer=2s";
    static final String RUHE = "wuehlmaus.bestand.ruhe=0s";
    static final String TAKT = "wuehlmaus.eingang.takt=100ms";

    private static final int ANZAHL = 1_500;
    private static final int ABSTUERZE = 3;

    @TempDir
    private static Path ordner;

    @DynamicPropertySource
    static void ablage(DynamicPropertyRegistry angaben) throws IOException {
        Path ablage = Files.createDirectories(ordner.resolve("ablage"));
        angaben.add("wuehlmaus.ablage", ablage::toString);
    }

    @Autowired
    private Eingangsueberwachung ueberwachung;

    @Autowired
    @Qualifier("arbeiter")
    private SmartLifecycle arbeiter;

    @Autowired
    private Zuordnungen zuordnungen;

    @Autowired
    private TransactionTemplate transaktion;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PostgreSQLContainer datenbank;

    @Test
    void jedeDateiIstDanachGenauEinmalImArchiv() throws Exception {
        ueberwachung.stop();
        arbeiter.stop();
        Zugriff.alsDienst(() -> jdbc.sql("""
                        insert into person (anmeldename, name, passwort_hash, rolle)
                        values ('erika', 'Erika', 'hash', 'verwalter')
                        """).update());
        Path ablage = ordner.resolve("ablage");
        Path eingang = Files.createDirectories(ablage.resolve("Eingang"));
        for (int i = 0; i < ANZAHL; i++) {
            Files.writeString(eingang.resolve("Datei " + i + ".txt"), "Inhalt " + i);
        }

        for (int i = 1; i <= ABSTUERZE; i++) {
            long genug = archiviert() + 100;
            try (var backend = new ZweitesBackend(
                    datenbank, ordner, Map.of("wuehlmaus.ablage", ablage.toString()), SPERRDAUER, RUHE, TAKT)) {
                BestandTest.warteBis(() -> {
                    ordneNeueZu();
                    assertThat(archiviert()).as(backend::ausgabe).isGreaterThan(genug);
                });
            }
            assertThat(archiviert()).as("Der Abbruch kam zu spät").isLessThan(ANZAHL);
        }

        arbeiter.start();
        ueberwachung.start();
        BestandTest.warteBis(() -> {
            ordneNeueZu();
            assertThat(archiviert()).isEqualTo(ANZAHL);
        });

        List<String> dateien;
        try (Stream<Path> alles = Files.walk(ablage)) {
            dateien = alles.filter(Files::isRegularFile)
                    .map(datei -> ablage.relativize(datei).toString().replace('\\', '/'))
                    .filter(pfad -> !pfad.startsWith("."))
                    .toList();
        }
        assertThat(dateien)
                .containsExactlyInAnyOrderElementsOf(IntStream.range(0, ANZAHL)
                        .mapToObj(i -> "Archiv/Gemeinsam/Versicherung/2025/2025-03-01 Datei " + i + ".txt")
                        .toList());
        for (String datei : dateien) {
            String nummer = datei.replaceAll(".* (\\d+)\\.txt", "$1");
            assertThat(ablage.resolve(datei)).hasContent("Inhalt " + nummer);
        }
        assertThat(texte("select pfad from datei")).containsExactlyInAnyOrderElementsOf(dateien);
        assertThat(texte("select id::text from dokument")).hasSize(ANZAHL);
        assertThat(texte("select id::text from dateibewegung where zustand = 'ausgefuehrt'"))
                .hasSize(2 * ANZAHL);
        assertThat(texte("select id::text from protokoll where art = 'datei_verschoben'"))
                .hasSize(2 * ANZAHL);
    }

    /** Das täte sonst die Einordnung, die ein LLM braucht. */
    private void ordneNeueZu() {
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            UUID kategorie = jdbc.sql("select id from kategorie where name = 'Versicherung'")
                    .query(UUID.class)
                    .single();
            for (var neu : jdbc.sql("select id, titel from dokument where ordner_id is null")
                    .query()
                    .listOfRows()) {
                zuordnungen.ordneZu(
                        (UUID) neu.get("id"),
                        new Vorschlag(
                                "Rechnung",
                                null,
                                LocalDate.of(2025, 3, 1),
                                null,
                                (String) neu.get("titel"),
                                new Ziel(null, kategorie),
                                List.of(),
                                false,
                                false,
                                List.of()));
            }
            return true;
        }));
    }

    private long archiviert() {
        return texte("select pfad from datei where pfad like 'Archiv/%'").size();
    }

    private List<String> texte(String abfrage) {
        return Zugriff.alsDienst(() -> jdbc.sql(abfrage).query(String.class).list());
    }
}
