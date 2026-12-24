package io.github.damaurer.wuehlmaus.suche;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Die Suchfunktionen mit 20.000 Dokumenten. Nur dabei zeigt sich, ob PostgreSQL die Indizes benutzt und
 * ob trotz Filter alle Treffer kommen. Die Eigenschaft gibt es nur, damit die Datenbank eine eigene ist.
 */
@SpringBootTest(properties = "wuehlmaus.test=viele-dokumente")
@Import(Datenbankcontainer.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class VieleDokumenteTest {

    private static final int DOKUMENTE = 20_000;
    private static final int TREFFER = 200;

    /**
     * So viele der ähnlichsten müssen unter den Treffern sein. Ein Haufen hat 500 Vektoren, nach dem Filter
     * auf ein Jahr noch 167. Alles dahinter ist vom Haufen der Frage etwa gleich weit weg und die Reihenfolge Zufall.
     */
    private static final int WICHTIGE = 100;

    /** So viele Haufen dienen nacheinander als Frage. Bei nur einer schwankt der Anteil um mehrere Prozent. */
    private static final int FRAGEN = 10;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PostgreSQLContainer datenbank;

    private UUID wenige;
    private UUID beschraenkteSicht;
    private UUID allesSehend;

    @BeforeAll
    void legeAn() throws SQLException {
        Testdokumente daten = new Testdokumente(jdbc);
        wenige = daten.person("Besitzt jedes hundertste");
        beschraenkteSicht = daten.person("Sieht nur Offenes");
        allesSehend = daten.person("Sieht alles");
        UUID offen = daten.ordner(null);
        UUID zu = daten.ordner(null);
        daten.beschraenkeOrdner(zu, allesSehend);
        alsVerwalter(
                """
                insert into dokument (titel, ordner_id, jahr)
                select 'Dokument ' || i, case when i %% 4 = 0 then '%s'::uuid else '%s'::uuid end,
                       case when i %% 200 = 1 then 2023 when i %% 3 = 0 then 2024 end
                  from generate_series(1, %d) i
                """.formatted(zu, offen, DOKUMENTE),
                """
                insert into dokument_besitzer select id, '%s' from dokument where nummer %% 100 = 0
                """.formatted(wenige),
                """
                insert into seite (dokument_id, nr, text, gewinnung) select id, 1, 'x', 'struktur' from dokument
                """,
                "select setseed(0.5)",
                """
                create table punkt as
                  select n, (select array_agg(random() - 0.5) from generate_series(1, 1024) where n > 0)::vector as v
                    from generate_series(1, 300) n
                """,
                "drop index abschnitt_vektor",
                // Vektoren in Haufen, denn auch echte liegen nicht gleichmäßig verteilt.
                """
                insert into abschnitt (dokument_id, seite, nr, text, vektor, vektor_modell)
                select d.id, 1, 1,
                       'Rechnung der Stadtwerke Musterhausen mit der Vorgangsnummer ' || 5000000 + d.nummer
                         || case when d.nummer % 50 = 0 then ' über Fernwärme ' else ' ' end
                         || repeat(md5(d.nummer::text) || ' ', 20),
                       haufen.v + rand.v, 'm'
                  from dokument d
                  join punkt haufen on haufen.n = 1 + d.nummer % 40
                  join punkt rand on rand.n = 41 + d.nummer * 7 % 259
                """,
                "set maintenance_work_mem = '512MB'",
                "set max_parallel_maintenance_workers = 0",
                """
                create index abschnitt_vektor on abschnitt using hnsw (vektor vector_cosine_ops)
                """,
                "analyze");
    }

    @Test
    void derVolltextNutztSeinenIndexAuchBeiHaeufigenWoertern() throws SQLException {
        long vorher = nutzungen("abschnitt_volltext");

        assertThat(wortlaut(allesSehend, "Vorgangsnummer 5012345", null)).isNotEmpty();

        assertThat(nutzungen("abschnitt_volltext")).isGreaterThan(vorher);
        assertThat(dauer(() -> wortlaut(allesSehend, "Rechnung der Stadtwerke Musterhausen über Fernwärme", null)))
                .isLessThan(Duration.ofSeconds(1));
    }

    @Test
    void derVolltextFindetTrotzFilterUndRechtenAlles() {
        // Fernwärme steht in 400 Dokumenten, 200 davon sind beschränkt und 200 gehören der einen Person.
        assertThat(wortlaut(allesSehend, "Fernwärme", null, 1000)).hasSize(400);
        assertThat(wortlaut(beschraenkteSicht, "Fernwärme", null, 1000)).hasSize(200);
        assertThat(wortlaut(allesSehend, "Fernwärme", wenige, 1000)).hasSize(200);
        assertThat(wortlaut(beschraenkteSicht, "Fernwärme", wenige, 1000)).isEmpty();
    }

    @Test
    void dieVektorsucheNutztIhrenIndexUndFindetFastAlles() throws SQLException {
        long vorher = nutzungen("abschnitt_vektor");

        assertThat(anteilGefunden(allesSehend, null, null)).isGreaterThan(0.95);
        assertThat(anteilGefunden(beschraenkteSicht, null, null)).isGreaterThan(0.95);
        // Ein Drittel bleibt übrig, das sind noch zu viele, um alle zu vergleichen.
        assertThat(anteilGefunden(allesSehend, null, 2024)).isGreaterThan(0.95);

        assertThat(nutzungen("abschnitt_vektor")).isGreaterThan(vorher);
        assertThat(dauer(() -> bedeutung(1, beschraenkteSicht, null, 2024))).isLessThan(Duration.ofSeconds(1));
    }

    /** Bleibt wenig übrig, vergleicht die Suche alles davon. Hier darf also gar nichts fehlen. */
    @Test
    void mitEngemFilterFehltKeinTreffer() {
        assertThat(anteilGefunden(allesSehend, wenige, null)).isEqualTo(1);
        assertThat(anteilGefunden(allesSehend, null, 2023)).isEqualTo(1);
        assertThat(bedeutung(1, allesSehend, null, 2023)).hasSize(100);
        assertThat(bedeutung(1, beschraenkteSicht, wenige, null)).isEmpty();
    }

    /** Der Durchschnitt über mehrere Fragen. */
    private double anteilGefunden(UUID person, @Nullable UUID besitzer, @Nullable Integer jahr) {
        return IntStream.rangeClosed(1, FRAGEN)
                .mapToDouble(frage -> anteilGefunden(frage, person, besitzer, jahr))
                .average()
                .orElseThrow();
    }

    /** Vergleicht mit dem, was ein Blick in jeden einzelnen Vektor ergibt. */
    private double anteilGefunden(int frage, UUID person, @Nullable UUID besitzer, @Nullable Integer jahr) {
        List<UUID> richtig = Zugriff.alsDienst(() -> jdbc.sql("""
                        select a.id from abschnitt a join dokument d on d.id = a.dokument_id
                         where (not d.beschraenkt or exists (
                                 select from dokument_sichtbar s where s.dokument_id = d.id and s.person_id = :person))
                           and (cast(:besitzer as uuid) is null or exists (
                                 select from dokument_besitzer b where b.dokument_id = d.id and b.person_id = :besitzer))
                           and (cast(:jahr as int) is null or d.jahr = :jahr)
                         order by (a.vektor <=> (select v from punkt where n = :frage)) + 0 limit :anzahl
                        """)
                .param("frage", frage)
                .param("person", person)
                .param("besitzer", besitzer == null ? null : new UUID[] {besitzer})
                .param("jahre", jahr == null ? null : new Integer[] {jahr})
                .param("anzahl", TREFFER)
                .query(UUID.class)
                .list());
        List<UUID> gefunden = bedeutung(frage, person, besitzer, jahr);
        assertThat(gefunden).hasSameSizeAs(richtig).doesNotHaveDuplicates();
        return (double) richtig.subList(0, WICHTIGE).stream()
                        .filter(gefunden::contains)
                        .count()
                / WICHTIGE;
    }

    private List<UUID> bedeutung(int frage, UUID person, @Nullable UUID besitzer, @Nullable Integer jahr) {
        String vektor = Zugriff.alsDienst(() -> jdbc.sql("select v::text from punkt where n = ?")
                .param(frage)
                .query(String.class)
                .single());
        return Zugriff.alsPerson(
                person,
                () -> jdbc.sql("""
                        select abschnitt_id from suche_bedeutung(
                          cast(:vektor as vector), 'm', :besitzer, :jahre, null, null, null, :anzahl)
                        """)
                        .param("vektor", vektor)
                        .param("besitzer", besitzer == null ? null : new UUID[] {besitzer})
                        .param("jahre", jahr == null ? null : new Integer[] {jahr})
                        .param("anzahl", TREFFER)
                        .query(UUID.class)
                        .list());
    }

    private List<UUID> wortlaut(UUID person, String frage, @Nullable UUID besitzer) {
        return wortlaut(person, frage, besitzer, TREFFER);
    }

    private List<UUID> wortlaut(UUID person, String frage, @Nullable UUID besitzer, int anzahl) {
        return Zugriff.alsPerson(
                person,
                () -> jdbc.sql("""
                        select abschnitt_id from suche_wortlaut(:frage, :besitzer, null, null, null, null, :anzahl)
                        """)
                        .param("frage", frage)
                        .param("besitzer", besitzer == null ? null : new UUID[] {besitzer})
                        .param("anzahl", anzahl)
                        .query(UUID.class)
                        .list());
    }

    private static Duration dauer(Runnable arbeit) {
        long beginn = System.nanoTime();
        arbeit.run();
        return Duration.ofNanos(System.nanoTime() - beginn);
    }

    /** PostgreSQL zählt mit, wie oft es einen Index benutzt. */
    private long nutzungen(String index) throws SQLException {
        // Verbindungen melden ihre Zahlen erst nach einer Pause von einer Sekunde oder auf Wunsch.
        for (UUID person : List.of(allesSehend, beschraenkteSicht)) {
            Zugriff.alsPerson(
                    person,
                    () -> jdbc.sql("select pg_stat_force_next_flush()::text")
                            .query(String.class)
                            .optional());
        }
        try (Connection verbindung = verwalter();
                Statement befehl = verbindung.createStatement();
                ResultSet zahl = befehl.executeQuery(
                        "select idx_scan from pg_stat_user_indexes where indexrelname = '" + index + "'")) {
            zahl.next();
            return zahl.getLong(1);
        }
    }

    private void alsVerwalter(String... befehle) throws SQLException {
        List<String> alle = new ArrayList<>(List.of(befehle));
        alle.add("grant select on punkt to wm_dienst");
        try (Connection verbindung = verwalter();
                Statement befehl = verbindung.createStatement()) {
            for (String text : alle) {
                befehl.execute(text);
            }
        }
    }

    private Connection verwalter() throws SQLException {
        return DriverManager.getConnection(datenbank.getJdbcUrl(), datenbank.getUsername(), datenbank.getPassword());
    }
}
