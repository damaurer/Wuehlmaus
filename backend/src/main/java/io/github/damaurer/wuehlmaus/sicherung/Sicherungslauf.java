package io.github.damaurer.wuehlmaus.sicherung;

import io.github.damaurer.wuehlmaus.ablage.Ablage;
import io.github.damaurer.wuehlmaus.ablage.AblageNichtErreichbar;
import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import io.github.damaurer.wuehlmaus.ablage.Dateiablage;
import io.github.damaurer.wuehlmaus.ablage.Eintrag;
import io.github.damaurer.wuehlmaus.ablage.Pruefsumme;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Ordnerschema;
import io.github.damaurer.wuehlmaus.sicherung.Sicherungsspeicher.Datei;
import io.github.damaurer.wuehlmaus.sicherung.Sicherungsspeicher.Verzeichnis;
import io.github.damaurer.wuehlmaus.sicherung.Sicherungsziel.Zustand;
import io.github.damaurer.wuehlmaus.zugaenge.Zugaenge;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.UncheckedIOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.NoSuchFileException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.crypto.SecretKey;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Erstellt eine Sicherung.
 *
 * <p>Datenbank und Liste der Dateien stammen aus demselben Augenblick (Snapshot). Die Dateien selbst folgen danach und
 * dürfen inzwischen umgezogen sein: Gesucht wird der Inhalt mit der Prüfsumme aus der Datenbank, und den ersetzt oder
 * löscht die Wühlmaus nie. Bricht das ab, beginnt der nächste Versuch von vorn, schon Gesichertes bleibt liegen.
 */
@Component
class Sicherungslauf {

    /** Zweck, aus dem der Schlüssel entsteht. Ändert er sich, sind alte Sicherungen nicht mehr lesbar. */
    static final String SCHLUESSELZWECK = "wuehlmaus-sicherung";

    private static final Logger LOG = LoggerFactory.getLogger(Sicherungslauf.class);
    private static final Duration GEDULD = Duration.ofSeconds(30);
    /** So oft kann eine Datei umziehen, während nach ihr gesucht wird. */
    private static final int VERSUCHE = 3;

    /** @param fehlende so viele Dateien nennt die Datenbank, zu denen es keinen Inhalt mehr gibt, obwohl niemand sie gelöscht hat */
    record Ergebnis(long dateien, long fehlende) {}

    /**
     * @param id leer, wenn die Datei noch auf dem Weg aus dem Eingang ist
     * @param nach dorthin zieht sie vielleicht gerade um
     */
    private record Gesucht(
            @Nullable UUID id, String pfad, @Nullable String nach, Pruefsumme inhalt, long groesse) {}

    /** Beim Lesen der Quelle, nicht beim Schreiben ans Ziel. */
    static final class Lesefehler extends IOException {
        Lesefehler(IOException ursache) {
            super(ursache);
        }
    }

    /** Was die gesicherte Datenbank enthält. */
    private record Augenblick(List<Gesucht> gesuchte, Map<String, Long> zeilen) {}

    static final class Quelle extends FilterInputStream {
        Quelle(InputStream inhalt) {
            super(inhalt);
        }

        @Override
        public int read(byte[] ziel, int ab, int laenge) throws IOException {
            try {
                return super.read(ziel, ab, laenge);
            } catch (IOException e) {
                throw new Lesefehler(e);
            }
        }
    }

    private final Sicherungsziel ziel;
    private final Datenbankabzug abzug;
    private final Dateiablage dateiablage;
    private final Zugaenge zugaenge;
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final Clock uhr;
    private final TransactionTemplate augenblick;

    Sicherungslauf(
            Sicherungsziel ziel,
            Datenbankabzug abzug,
            Dateiablage dateiablage,
            Zugaenge zugaenge,
            JdbcClient jdbc,
            JsonMapper json,
            Clock uhr,
            PlatformTransactionManager transaktionen) {
        this.ziel = ziel;
        this.abzug = abzug;
        this.dateiablage = dateiablage;
        this.zugaenge = zugaenge;
        this.jdbc = jdbc;
        this.json = json;
        this.uhr = uhr;
        this.augenblick = new TransactionTemplate(transaktionen);
        augenblick.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        augenblick.setReadOnly(true);
    }

    /** Nur in {@code Zugriff.alsDienst} und nie zweimal gleichzeitig. */
    Ergebnis sichere(UUID kennung) throws SicherungGescheitert, InterruptedException {
        SecretKey schluessel = zugaenge.ableitung(SCHLUESSELZWECK)
                .orElseThrow(() -> new SicherungGescheitert(Text.von("sicherung.grund.schluesselFehlt")));
        verlangeZiel(kennung);
        try {
            return sichere(
                    kennung,
                    dateiablage.ablage(),
                    new Sicherungsspeicher(ziel.wurzel(), new Chiffre(schluessel), json));
        } catch (AblageNichtErreichbar e) {
            throw new SicherungGescheitert(Text.von("sicherung.grund.ablage"), e);
        } catch (Datenbankabzug.Fehlgeschlagen e) {
            throw new SicherungGescheitert(Text.von("sicherung.grund.datenbank"), e);
        } catch (IOException e) {
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
            verlangeZiel(kennung);
            throw new SicherungGescheitert(
                    voll(e) ? Text.von("sicherung.grund.voll") : Text.von("sicherung.grund.schreiben"), e);
        }
    }

    private Ergebnis sichere(UUID kennung, Ablage ablage, Sicherungsspeicher speicher)
            throws IOException, InterruptedException, SicherungGescheitert {
        Set<String> vorhandene = speicher.vorhandene();
        // Vor dem Augenblick: Was danach noch im Eingang liegt, kennt die Datenbank nicht.
        List<Datei> imEingang = sichereEingang(ablage, speicher, vorhandene);

        Instant zeit = Sicherungsspeicher.alsZeit(uhr.instant());
        Augenblick stand = sichereDatenbank(zeit, speicher);
        List<Gesucht> gesuchte = stand.gesuchte();
        pruefePlatz(gesuchte, speicher, vorhandene);

        List<Datei> dateien = new ArrayList<>();
        Set<String> bekannte = new HashSet<>();
        List<String> fehlende = new ArrayList<>();
        int geloeschte = 0;
        for (Gesucht datei : gesuchte) {
            Optional<Pruefsumme> inhalt = sichere(datei, ablage, speicher, vorhandene);
            if (inhalt.isPresent()) {
                dateien.add(new Datei(datei.pfad(), inhalt.get().sha256()));
                bekannte.add(inhalt.get().sha256());
            } else if (datei.id() != null) {
                fehlende.add(datei.pfad());
                geloeschte += inzwischenGeloescht(datei.id()) ? 1 : 0;
            }
        }
        // Zwischen Durchsicht und Augenblick aufgenommen: Zurückgespielt käme die Datei sonst noch einmal herein.
        imEingang.stream().filter(datei -> !bekannte.contains(datei.sha256())).forEach(dateien::add);
        int verlorene = fehlende.size() - geloeschte;
        if (verlorene > 0) {
            LOG.warn("In der Ablage fehlen Dateien, die Sicherung enthält sie nicht: {}", verlorene);
        }
        speicher.schliesseAb(
                new Verzeichnis(Sicherungsspeicher.FASSUNG, zeit, kennung, dateien, fehlende, stand.zeilen()));
        raeumeAuf(speicher);
        return new Ergebnis(dateien.size(), verlorene);
    }

    private void verlangeZiel(UUID kennung) throws SicherungGescheitert, InterruptedException {
        Zustand zustand = ziel.pruefe(Optional.of(kennung), GEDULD).zustand();
        if (Thread.interrupted()) {
            throw new InterruptedException();
        }
        if (zustand != Zustand.BEREIT) {
            throw new SicherungGescheitert(zustand.text());
        }
    }

    private List<Datei> sichereEingang(Ablage ablage, Sicherungsspeicher speicher, Set<String> vorhandene)
            throws IOException, InterruptedException {
        List<Datei> gesichert = new ArrayList<>();
        Deque<Ablagepfad> ordner = new ArrayDeque<>(List.of(Ordnerschema.EINGANG));
        while (!ordner.isEmpty()) {
            List<Eintrag> inhalt;
            try (Stream<Eintrag> eintraege = ablage.listeAuf(ordner.pop())) {
                inhalt = eintraege.toList();
            } catch (UncheckedIOException e) {
                throw e.getCause();
            } catch (NoSuchFileException | AccessDeniedException e) {
                continue;
            }
            for (Eintrag eintrag : inhalt) {
                if (eintrag instanceof Eintrag.Ordner) {
                    ordner.push(eintrag.pfad());
                    continue;
                }
                try {
                    Pruefsumme summe = ablage.pruefsumme(eintrag.pfad());
                    if (!vorhandene.contains(speicher.name(summe))) {
                        summe = schreibe(eintrag.pfad(), ablage, speicher, vorhandene);
                    }
                    gesichert.add(new Datei(eintrag.pfad().wert(), summe.sha256()));
                } catch (NoSuchFileException | AccessDeniedException | Lesefehler e) {
                    pruefeLesefehler(ablage);
                }
            }
        }
        return gesichert;
    }

    /** Die Transaktion bleibt offen, bis {@code pg_dump} fertig ist, denn nur so lange gibt es den Augenblick. */
    private Augenblick sichereDatenbank(Instant zeit, Sicherungsspeicher speicher)
            throws IOException, InterruptedException {
        try {
            return augenblick.execute(status -> {
                String name = jdbc.sql("select pg_export_snapshot()")
                        .query(String.class)
                        .single();
                try {
                    speicher.schreibeDatenbank(zeit, ziel -> abzug.schreibe(name, ziel));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new UncheckedIOException(new InterruptedIOException());
                }
                List<Gesucht> gesuchte = jdbc.sql("""
                                select d.id, d.pfad, b.nach_pfad, d.sha256, d.groesse
                                  from datei d left join dateibewegung b on b.datei_id = d.id and b.zustand = 'geplant'
                                 where d.ablage_id is not null
                                union all
                                select id, pfad, null, sha256, groesse from email where pfad is not null
                                union all
                                select id, pfad, null, sha256, groesse from sendung where pfad is not null
                                union all
                                select null, von_pfad, nach_pfad, sha256, 0
                                  from dateibewegung where datei_id is null and zustand = 'geplant'
                                """)
                        .query((satz, nummer) -> new Gesucht(
                                satz.getObject("id", UUID.class),
                                satz.getString("pfad"),
                                satz.getString("nach_pfad"),
                                new Pruefsumme(HexFormat.of().formatHex(satz.getBytes("sha256"))),
                                satz.getLong("groesse")))
                        .list();
                return new Augenblick(gesuchte, zaehleZeilen());
            });
        } catch (UncheckedIOException e) {
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
            throw e.getCause();
        }
    }

    /** Von allen Tabellen, die der Dienst lesen darf. */
    private Map<String, Long> zaehleZeilen() {
        List<String> tabellen = jdbc.sql("""
                        select relname from pg_class
                         where relnamespace = 'public'::regnamespace and relkind = 'r'
                           and has_table_privilege(oid, 'select')
                        """).query(String.class).list();
        Map<String, Long> zeilen = new TreeMap<>();
        for (String tabelle : tabellen) {
            zeilen.put(tabelle, Zeilenzahl.von(jdbc, tabelle));
        }
        return zeilen;
    }

    /** Besser gleich aufhören, als den Platz am Ziel erst ganz zu füllen. */
    private void pruefePlatz(List<Gesucht> gesuchte, Sicherungsspeicher speicher, Set<String> vorhandene)
            throws IOException, SicherungGescheitert {
        long frei = ziel.freierPlatz();
        long noetig = gesuchte.stream()
                .filter(datei -> !vorhandene.contains(speicher.name(datei.inhalt())))
                .collect(Collectors.toMap(Gesucht::inhalt, Gesucht::groesse, Math::max))
                .values()
                .stream()
                .mapToLong(Long::longValue)
                .sum();
        // Manche Freigaben kennen den freien Platz nicht und melden 0. Ist dort wirklich alles voll, scheitert
        // das Schreiben.
        if (frei > 0 && noetig > frei) {
            LOG.warn("Am Ziel der Sicherung sind {} Byte frei, es fehlen dort aber noch {}", frei, noetig);
            throw new SicherungGescheitert(Text.von("sicherung.grund.voll"));
        }
    }

    /** @return leer, wenn es die Datei nicht mehr gibt */
    private Optional<Pruefsumme> sichere(
            Gesucht datei, Ablage ablage, Sicherungsspeicher speicher, Set<String> vorhandene)
            throws IOException, InterruptedException {
        if (vorhandene.contains(speicher.name(datei.inhalt()))) {
            return Optional.of(datei.inhalt());
        }
        Pruefsumme anderer = null;
        for (int versuch = 0; versuch < VERSUCHE; versuch++) {
            for (String pfad : orte(datei)) {
                try {
                    Pruefsumme gelesen = schreibe(new Ablagepfad(pfad), ablage, speicher, vorhandene);
                    if (gelesen.equals(datei.inhalt())) {
                        return Optional.of(gelesen);
                    }
                    anderer = gelesen;
                } catch (NoSuchFileException | AccessDeniedException | Lesefehler e) {
                    pruefeLesefehler(ablage);
                }
            }
        }
        // Jemand hat die Datei an der Wühlmaus vorbei geändert. Dann ist das der einzige Inhalt, den es gibt.
        return Optional.ofNullable(anderer);
    }

    /** Dann fehlt nichts: Jemand hat das Dokument endgültig gelöscht, während die Sicherung lief. */
    private boolean inzwischenGeloescht(UUID datei) {
        return !jdbc.sql("""
                        select exists (select from datei where id = :id)
                            or exists (select from email where id = :id and pfad is not null)
                            or exists (select from sendung where id = :id and pfad is not null)
                        """).param("id", datei).query(Boolean.class).single();
    }

    /** Wo die Datei jetzt liegen kann, sie zieht vielleicht gerade um. */
    private Set<String> orte(Gesucht datei) {
        Set<String> orte = new LinkedHashSet<>();
        orte.add(datei.pfad());
        if (datei.nach() != null) {
            orte.add(datei.nach());
        }
        if (datei.id() != null) {
            orte.addAll(
                    jdbc.sql("""
                            select nach_pfad from dateibewegung where datei_id = :id and zustand = 'geplant'
                            union all select pfad from datei where id = :id
                            """).param("id", datei.id()).query(String.class).list());
        }
        return orte;
    }

    private static Pruefsumme schreibe(
            Ablagepfad pfad, Ablage ablage, Sicherungsspeicher speicher, Set<String> vorhandene)
            throws IOException, InterruptedException {
        try (InputStream inhalt = new Quelle(ablage.lies(pfad))) {
            Pruefsumme summe = speicher.schreibeInhalt(inhalt);
            vorhandene.add(speicher.name(summe));
            return summe;
        }
    }

    /** Eine einzelne unlesbare Datei hält die Sicherung nicht auf, eine fehlende Ablage schon. */
    private static void pruefeLesefehler(Ablage ablage) throws IOException, InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException();
        }
        try (Stream<Eintrag> eintraege = ablage.listeAuf(Ablagepfad.WURZEL)) {
            eintraege.findAny();
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
    }

    /** Die neue Sicherung gilt auch, wenn das scheitert. Dann räumt die nächste auf. */
    private void raeumeAuf(Sicherungsspeicher speicher) throws InterruptedException {
        try {
            speicher.raeumeAuf(Aufbewahrung.behalte(speicher.zeiten(), uhr.getZone()));
        } catch (IOException e) {
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
            LOG.warn("Alte Sicherungen ließen sich nicht aufräumen", e);
        }
    }

    private static boolean voll(Throwable fehler) {
        for (Throwable e = fehler; e != null; e = e.getCause()) {
            String meldung = String.valueOf(e.getMessage()).toLowerCase(Locale.ROOT);
            if (meldung.contains("no space left") || meldung.contains("quota exceeded")) {
                return true;
            }
        }
        return false;
    }
}
