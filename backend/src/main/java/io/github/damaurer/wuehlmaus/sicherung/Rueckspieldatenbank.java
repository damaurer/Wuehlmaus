package io.github.damaurer.wuehlmaus.sicherung;

import io.github.damaurer.wuehlmaus.auftraege.Tagesaufgabe;
import io.github.damaurer.wuehlmaus.sicherung.Sicherungsspeicher.Verzeichnis;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationState;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Spielt den Abzug zuerst in eine zweite Datenbank ein. Erst wenn alles geprüft ist und auch die Dateien da sind,
 * bekommt sie den Namen der eigentlichen. Bis dahin lässt sich jederzeit abbrechen und von vorn beginnen.
 */
final class Rueckspieldatenbank implements AutoCloseable {

    /** Eine beliebige feste Zahl, damit der Befehl nicht zweimal gleichzeitig läuft. */
    private static final long SPERRE = 0x5755454CL;

    private final Datenbankzugang ziel;
    private final Datenbankzugang neu;
    private final String vorher;
    private final String pgRestore;
    private final SingleConnectionDataSource server;
    private final JdbcClient verwaltung;

    /** @param ziel die Datenbank, mit der das Backend arbeitet */
    Rueckspieldatenbank(Datenbankzugang ziel, String pgRestore) throws SQLException {
        this.ziel = ziel;
        this.neu = ziel.zu(ziel.name() + "_zurueck");
        this.vorher = ziel.name() + "_vorher";
        this.pgRestore = pgRestore;
        Connection verbindung = ziel.zu("postgres").quelle().getConnection();
        this.server = new SingleConnectionDataSource(verbindung, true);
        this.verwaltung = JdbcClient.create(server);
    }

    /** Sieht nach, ob hier nichts verloren geht, und legt danach die Rollen und eine leere Datenbank zum Vergleich an. */
    void bereiteVor() throws Rueckspielfehler {
        if (!verwaltung
                .sql("select pg_try_advisory_lock(?)")
                .param(SPERRE)
                .query(Boolean.class)
                .single()) {
            throw new Rueckspielfehler("Es läuft schon ein anderes Zurückspielen.");
        }
        verlangeLeere();
        // Damit entstehen auch die Rollen. Sie gelten für den ganzen Server und stehen in keinem Abzug.
        flyway(ziel).migrate();
        // Reste eines abgebrochenen Versuchs
        loesche(neu.name());
        loesche(vorher);
    }

    /** @param abzug wird bis zum Ende gelesen. Ist er unvollständig oder verändert, scheitert das Einspielen */
    void spieleEin(InputStream abzug) throws IOException, InterruptedException, Rueckspielfehler {
        verwaltung
                .sql("create database " + name(neu.name()) + " template template0")
                .update();
        ProcessBuilder befehl =
                new ProcessBuilder(List.of(pgRestore, "--exit-on-error", "--no-password", "--dbname=" + neu.name()));
        befehl.environment().putAll(neu.umgebung());
        // Mehrere Prozesse bräuchten für den Vektorindex mehr gemeinsamen Speicher, als Docker einem Container gibt.
        // Ein einzelner mit viel eigenem Speicher ist bei vielen Dokumenten auch viel schneller als mit der
        // Voreinstellung.
        befehl.environment().put("PGOPTIONS", "-c max_parallel_maintenance_workers=0 -c maintenance_work_mem=1GB");
        Process prozess;
        try {
            prozess = befehl.start();
        } catch (IOException e) {
            throw new Rueckspielfehler("pg_restore lässt sich nicht starten.", e);
        }
        try {
            CompletableFuture<String> fehlertext = new CompletableFuture<>();
            Thread.ofVirtual().start(() -> fehlertext.complete(Fehlerausgabe.lies(prozess.getErrorStream())));
            Thread.ofVirtual().start(() -> Fehlerausgabe.lies(prozess.getInputStream()));
            try (OutputStream eingabe = prozess.getOutputStream()) {
                abzug.transferTo(eingabe);
            } catch (IOException e) {
                // Hört pg_restore selbst auf, sagt es unten, warum. Sonst ließ sich der Abzug nicht lesen.
                if (e instanceof Sicherungslauf.Lesefehler) {
                    throw e;
                }
            }
            if (prozess.waitFor() != 0) {
                throw new Rueckspielfehler(
                        "Die Datenbank ließ sich nicht einspielen. pg_restore meldet:\n" + fehlertext.join());
            }
        } finally {
            prozess.destroyForcibly();
        }
    }

    /** @return Tabellen, die jetzt eine andere Zahl an Zeilen haben als beim Sichern */
    Set<String> andereZeilenzahl(Map<String, Long> erwartet) {
        JdbcClient jdbc = eingespielte();
        Set<String> vorhanden = Set.copyOf(jdbc.sql("""
                        select relname::text from pg_class where relnamespace = 'public'::regnamespace and relkind = 'r'
                        """).query(String.class).list());
        return erwartet.entrySet().stream()
                .filter(tabelle -> !vorhanden.contains(tabelle.getKey())
                        || Zeilenzahl.von(jdbc, tabelle.getKey()) != tabelle.getValue())
                .map(Map.Entry::getKey)
                .collect(Collectors.toCollection(TreeSet::new));
    }

    /** Bringt die eingespielte Datenbank auf den Stand dieser Version der Wühlmaus. */
    void bringeAufStand() throws Rueckspielfehler {
        Flyway flyway = flyway(neu);
        if (Arrays.stream(flyway.info().all())
                .anyMatch(schritt -> schritt.getState() == MigrationState.FUTURE_SUCCESS)) {
            throw new Rueckspielfehler("""
                    Die Sicherung stammt von einer neueren Version der Wühlmaus. Hole dir mindestens diese Version, baue
                    die Images neu und versuche es noch einmal.""");
        }
        flyway.migrate();
    }

    /** @return Tabellen und Funktionen, bei denen Rechte von denen einer neuen Installation abweichen */
    Set<String> andereRechte() {
        return Rechtevergleich.abweichungen(JdbcClient.create(ziel.quelle()), eingespielte());
    }

    /**
     * Trägt nach, dass die eingespielte Sicherung gelungen ist, denn das weiß sie selbst noch nicht. Die nächste kommt
     * erst wieder nachts: Gleich nach dem Start ersetzte sie sonst die von heute.
     */
    void vermerkeSicherung(Verzeichnis verzeichnis, ZonedDateTime jetzt) {
        JdbcClient jdbc = eingespielte();
        OffsetDateTime zeit = verzeichnis.zeit().atOffset(ZoneOffset.UTC);
        jdbc.sql("""
                        insert into sicherung (begonnen_am, beendet_am, gelungen, dateien, fehlende)
                        values (?, ?, true, ?, ?)
                        """)
                .params(
                        zeit,
                        zeit,
                        verzeichnis.dateien().size(),
                        verzeichnis.fehlende().size())
                .update();
        // Nach der Sicherung ist sie vielleicht noch hinausgegangen. Ein zweites Mal darf das nicht geschehen.
        jdbc.sql("""
                        update sendung set zustand = 'unklar', beendet_am = now(), nachsehen_am = now()
                         where zustand in ('wartet', 'laeuft')
                        """).update();
        Tagesaufgabe.lasseAus(jdbc, SicherungErstellen.NAME, SicherungErstellen.UHRZEIT, jetzt);
    }

    /** Leer, wenn die gesicherte Installation nie eine Ablage hatte. */
    Optional<UUID> ablage() {
        return eingespielte().sql("select id from ablage").query(UUID.class).optional();
    }

    long dokumente() {
        return Zeilenzahl.von(eingespielte(), "dokument");
    }

    /** Pfade in der Ablage, die die Datenbank nennt, mit ihrer Größe. */
    Map<String, Long> dateien() {
        return eingespielte()
                .sql("select pfad, groesse from datei where ablage_id is not null")
                .query((satz, nummer) -> Map.entry(satz.getString("pfad"), satz.getLong("groesse")))
                .list()
                .stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    /** Ab jetzt arbeitet das Backend mit der eingespielten Datenbank. */
    void uebernimm() throws Rueckspielfehler {
        // Ohne Statistik wäre die Suche bis zur nächsten Wartung der Datenbank langsam.
        eingespielte().sql("analyze").update();
        verlangeLeere();
        try {
            new TransactionTemplate(new JdbcTransactionManager(server)).executeWithoutResult(status -> {
                benenneUm(ziel.name(), vorher);
                benenneUm(neu.name(), ziel.name());
            });
        } catch (DataAccessException e) {
            throw new Rueckspielfehler("""
                    Eine der Datenbanken ist noch in Benutzung. Halte das Backend mit "docker compose stop backend" an und
                    versuche es noch einmal.
                    PostgreSQL meldet:\s""" + e.getMessage(), e);
        }
        try {
            loesche(vorher);
        } catch (DataAccessException e) {
            // Sie ist leer und stört nicht. Der nächste Aufruf räumt sie weg.
        }
    }

    @Override
    public void close() {
        server.destroy();
    }

    private void verlangeLeere() throws Rueckspielfehler {
        if (verwaltung
                .sql("select exists (select from pg_stat_activity where usename in ('wm_person', 'wm_dienst'))")
                .query(Boolean.class)
                .single()) {
            throw new Rueckspielfehler("""
                    Das Backend läuft noch. Halte es mit "docker compose stop backend" an und versuche es noch einmal.""");
        }
        JdbcClient jdbc = JdbcClient.create(ziel.quelle());
        boolean eingerichtet = jdbc.sql("select to_regclass('public.person') is not null")
                .query(Boolean.class)
                .single();
        if (eingerichtet && Zeilenzahl.von(jdbc, "person") > 0) {
            throw new Rueckspielfehler("""
                    Auf diesem Gerät ist die Wühlmaus schon eingerichtet. Zurückspielen geht nur in eine leere Datenbank, damit
                    nichts verloren geht. Wie du dorthin kommst, steht in docs/entwicklung.md unter „Sicherung zurückspielen“.""");
        }
    }

    private JdbcClient eingespielte() {
        return JdbcClient.create(neu.quelle());
    }

    private void loesche(String datenbank) {
        verwaltung.sql("drop database if exists " + name(datenbank)).update();
    }

    private void benenneUm(String alt, String neuer) {
        verwaltung
                .sql("alter database " + name(alt) + " rename to " + name(neuer))
                .update();
    }

    /** Namen von Datenbanken lassen sich nicht als Wert übergeben. */
    private static String name(String datenbank) {
        return "\"" + datenbank.replace("\"", "\"\"") + "\"";
    }

    private static Flyway flyway(Datenbankzugang zugang) {
        return Flyway.configure().dataSource(zugang.quelle()).load();
    }
}
