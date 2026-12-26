package io.github.damaurer.wuehlmaus.versand;

import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import io.github.damaurer.wuehlmaus.ablage.Dateiablage;
import io.github.damaurer.wuehlmaus.ablage.Pruefsumme;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Fassungen;
import io.github.damaurer.wuehlmaus.dokumente.Fassungen.Verschickte;
import io.github.damaurer.wuehlmaus.postfaecher.Postausgang;
import io.github.damaurer.wuehlmaus.postfaecher.Postausgang.NichtVerschickt;
import io.github.damaurer.wuehlmaus.postfaecher.Versandfehler;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Bringt bestätigte Sendungen hinaus, jede höchstens einmal.
 *
 * <p>Was gerade geschieht, steht immer schon in der Datenbank, bevor es geschieht. Endet die Anwendung mittendrin, sagt
 * {@code uebergabe_am}, was noch gilt: Fehlt es, hat der Mailserver sicher nichts angenommen, und die Karte ist wieder
 * offen. Steht es da, lässt es sich nicht mehr wissen. Dann sieht die Wühlmaus im Postfach nach und schickt nie von selbst
 * noch einmal. Auch die Datenbank lässt keinen Weg zurück.
 */
@Component
class Zustellung implements SmartLifecycle {

    private static final Logger LOG = LoggerFactory.getLogger(Zustellung.class);

    /** War das Gerät so lange aus, will die Person es vielleicht nicht mehr. */
    private static final Duration GILT = Duration.ofHours(1);

    /** So lange nach jedem Versuch sieht sie wieder im Postfach nach. Danach nur, wenn die Person es möchte. */
    private static final List<Duration> NOCH_EINMAL =
            List.of(Duration.ofMinutes(1), Duration.ofMinutes(10), Duration.ofHours(1), Duration.ofDays(1));

    private record Sendung(
            UUID id,
            UUID karte,
            UUID person,
            UUID postfach,
            String empfaenger,
            String nachrichtId,
            boolean gesendet,
            @Nullable String pfad,
            @Nullable String sha256,
            int versuche) {}

    private static final String ABFRAGE = """
            select s.id, s.karte_id as karte, s.person_id as person, k.postfach_id as postfach, k.empfaenger, s.nachricht_id, s.zustand = 'gesendet' as gesendet,
                   s.pfad, encode(s.sha256, 'hex') as sha256, s.versuche
              from sendung s join versandkarte k on k.id = s.karte_id
            """;

    private final JdbcClient jdbc;
    private final Postausgang postausgang;
    private final Dateiablage dateiablage;
    private final Fassungen fassungen;
    private final List<Versandfolge> folgen;
    private final TransactionTemplate transaktion;
    private final Duration takt;

    private final Map<UUID, Thread> laufende = new ConcurrentHashMap<>();
    private final Semaphore geaendert = new Semaphore(0);

    private volatile @Nullable Thread thread;

    /** @param takt so oft wird nachgesehen, ob etwas ansteht */
    Zustellung(
            JdbcClient jdbc,
            Postausgang postausgang,
            Dateiablage dateiablage,
            Fassungen fassungen,
            List<Versandfolge> folgen,
            TransactionTemplate transaktion,
            @Value("${wuehlmaus.versand.takt}") Duration takt) {
        this.jdbc = jdbc;
        this.postausgang = postausgang;
        this.dateiablage = dateiablage;
        this.fassungen = fassungen;
        this.folgen = folgen;
        this.transaktion = transaktion;
        this.takt = takt;
    }

    /** Sieht sofort nach, ob etwas ansteht. */
    void siehNach() {
        geaendert.release();
    }

    @Override
    public synchronized void start() {
        if (thread == null) {
            thread = Thread.ofPlatform().daemon().name("versand").unstarted(this::laufe);
            thread.start();
        }
    }

    @Override
    public synchronized void stop() {
        if (thread != null) {
            thread.interrupt();
            thread = null;
            laufende.values().forEach(Thread::interrupt);
        }
    }

    @Override
    public boolean isRunning() {
        return thread != null;
    }

    private void laufe() {
        try {
            while (thread == Thread.currentThread()) {
                try {
                    Zugriff.alsDienst(() -> {
                        raeumeAuf();
                        return null;
                    });
                    for (Sendung sendung : Zugriff.alsDienst(() -> bereit("s.zustand = 'wartet'"))) {
                        beginne(sendung, () -> verschicke(sendung));
                    }
                    for (Sendung sendung : Zugriff.alsDienst(() -> bereit("s.nachsehen_am <= now()"))) {
                        beginne(sendung, () -> sucheImPostfach(sendung));
                    }
                } catch (RuntimeException e) {
                    // Meist ist die Datenbank kurz weg.
                    LOG.error("Der Postausgang ließ sich nicht abfragen", e);
                }
                geaendert.tryAcquire(takt.toMillis(), TimeUnit.MILLISECONDS);
                geaendert.drainPermits();
            }
        } catch (InterruptedException e) {
            // Die Anwendung endet.
        }
    }

    /**
     * Was ein Absturz mittendrin liegen ließ. Läuft bei jedem Durchgang mit, denn auch ohne Absturz kann die Datenbank
     * gerade dann weg sein, wenn das Ergebnis feststeht.
     */
    private void raeumeAuf() {
        for (UUID id : jdbc.sql("select id from sendung where zustand = 'laeuft'")
                .query(UUID.class)
                .list()) {
            if (!laufende.containsKey(id)) {
                klaere(id);
            }
        }
        jdbc.sql("""
                        select id from sendung where zustand = 'wartet' and bestaetigt_am < ?
                        """)
                .param(Instant.now().minus(GILT).atOffset(ZoneOffset.UTC))
                .query(UUID.class)
                .list()
                .forEach(id -> scheitere(id, Versandfehler.ZU_ALT));
    }

    private List<Sendung> bereit(String wann) {
        return jdbc.sql(ABFRAGE + " where " + wann + " order by s.bestaetigt_am")
                .query(Sendung.class)
                .list();
    }

    private interface Arbeit {
        void erledige() throws InterruptedException;
    }

    private void beginne(Sendung sendung, Arbeit arbeit) {
        Thread neuer = Thread.ofVirtual().name("versand-" + sendung.id()).unstarted(() -> {
            try {
                Zugriff.alsDienst(() -> {
                    arbeit.erledige();
                    return null;
                });
            } catch (InterruptedException e) {
                // Die Anwendung endet. Was gilt, klärt der nächste Start.
            } catch (RuntimeException e) {
                LOG.error("Eine Sendung ließ sich nicht vermerken", e);
            } finally {
                laufende.remove(sendung.id());
                siehNach();
            }
        });
        if (laufende.putIfAbsent(sendung.id(), neuer) == null) {
            neuer.start();
        }
    }

    private void verschicke(Sendung sendung) throws InterruptedException {
        if (jdbc.sql("update sendung set zustand = 'laeuft' where id = ? and zustand = 'wartet'")
                        .param(sendung.id())
                        .update()
                == 0) {
            return;
        }
        Path nachricht = null;
        try {
            nachricht = Files.createTempFile("wuehlmaus-versand", ".eml");
            Path fertig = lies(sendung, nachricht);
            boolean angenommen = postausgang.verschicke(
                    sendung.postfach(),
                    sendung.empfaenger(),
                    () -> Files.newInputStream(fertig),
                    () -> beginneUebergabe(sendung.id()));
            // Auch eine angenommene sucht sie danach im Postfach, wegen der Kopie unter „Gesendet“.
            transaktion.executeWithoutResult(status -> {
                int vermerkt = jdbc.sql("""
                                update sendung set zustand = ?, beendet_am = now(), nachsehen_am = now()
                                 where id = ? and zustand in ('laeuft', 'unklar')
                                """)
                        .params(angenommen ? "gesendet" : "unklar", sendung.id())
                        .update();
                if (angenommen && vermerkt == 1) {
                    schliesseAb(sendung);
                }
            });
        } catch (NichtVerschickt e) {
            LOG.warn("Eine E-Mail ging nicht hinaus: {}", e.art());
            scheitere(sendung.id(), e.art());
        } catch (IOException e) {
            LOG.error("Eine E-Mail zum Verschicken ließ sich nicht lesen", e);
            scheitere(sendung.id(), Versandfehler.ABGEBROCHEN);
        } finally {
            loesche(nachricht);
        }
    }

    /** Was als Entwurf mitging, kommt jetzt zum Original. */
    private void schliesseAb(Sendung sendung) {
        List<UUID> verschickte = jdbc.sql(
                        "select fassung_id from versandanhang where karte_id = ? and fassung_id is not null")
                .param(sendung.karte())
                .query(UUID.class)
                .list();
        if (verschickte.isEmpty()) {
            return;
        }
        for (Verschickte fassung : fassungen.uebernimm(verschickte)) {
            folgen.forEach(folge -> folge.verschickt(sendung.person(), fassung));
        }
    }

    /** Nur einmal, und nur, solange niemand die Sendung inzwischen aufgegeben hat. */
    private boolean beginneUebergabe(UUID id) {
        return jdbc.sql("""
                        update sendung set uebergabe_am = now()
                         where id = ? and zustand = 'laeuft' and uebergabe_am is null
                        """).param(id).update() == 1;
    }

    private void klaere(UUID id) {
        jdbc.sql("""
                        update sendung set zustand = 'unklar', beendet_am = now(), nachsehen_am = now()
                         where id = ? and zustand = 'laeuft' and uebergabe_am is not null
                        """).param(id).update();
        scheitere(id, Versandfehler.ABGEBROCHEN);
    }

    /** Nur, wenn sie sicher nicht hinausging. Danach ist die Karte wieder offen und lässt sich noch einmal bestätigen. */
    private void scheitere(UUID id, Versandfehler grund) {
        List<String> pfade = jdbc.sql("select pfad from sendung where id = ? and pfad is not null")
                .param(id)
                .query(String.class)
                .list();
        boolean abgelehnt = grund == Versandfehler.ABGELEHNT || grund == Versandfehler.ZU_GROSS;
        int geaendert = jdbc.sql("""
                        update sendung
                           set zustand = 'gescheitert', fehler = :fehler, beendet_am = now(),
                               pfad = null, sha256 = null, groesse = null
                         where id = :id and zustand in ('wartet', 'laeuft') and (uebergabe_am is null or :abgelehnt)
                        """)
                .param("fehler", grund.gespeichert())
                .param("id", id)
                .param("abgelehnt", abgelehnt)
                .update();
        if (geaendert == 1) {
            for (String pfad : pfade) {
                try {
                    dateiablage.ablage().loesche(new Ablagepfad(pfad));
                } catch (IOException e) {
                    LOG.warn("Eine nicht verschickte E-Mail ließ sich nicht löschen", e);
                }
            }
        }
    }

    /** Sucht eine unklare Sendung oder die Kopie einer gesendeten und legt sie dort ab, wenn sie fehlt. */
    private void sucheImPostfach(Sendung sendung) throws InterruptedException {
        Path nachricht = null;
        boolean da = false;
        try {
            if (sendung.gesendet() && sendung.pfad() != null) {
                nachricht = Files.createTempFile("wuehlmaus-versand", ".eml");
                Path fertig = lies(sendung, nachricht);
                da = postausgang.siehNach(
                        sendung.postfach(), sendung.nachrichtId(), () -> Files.newInputStream(fertig));
            } else {
                da = postausgang.siehNach(sendung.postfach(), sendung.nachrichtId(), null);
            }
        } catch (NichtVerschickt e) {
            LOG.warn("In einem Postfach ließ sich nicht nach einer verschickten E-Mail sehen: {}", e.art());
        } catch (IOException e) {
            LOG.error("Eine verschickte E-Mail ließ sich nicht lesen", e);
        } finally {
            loesche(nachricht);
        }
        Instant wieder = da || sendung.versuche() >= NOCH_EINMAL.size()
                ? null
                : Instant.now().plus(NOCH_EINMAL.get(sendung.versuche()));
        boolean gefunden = da;
        transaktion.executeWithoutResult(status -> {
            int vermerkt = jdbc.sql("""
                        update sendung
                           set zustand = case when :da then 'gesendet' else zustand end,
                               kopie_am = case when :da then now() end, nachsehen_am = :wieder, versuche = versuche + 1
                         where id = :id and zustand in ('gesendet', 'unklar')
                        """)
                    .param("da", gefunden)
                    .param(
                            "wieder",
                            wieder == null ? null : wieder.atOffset(ZoneOffset.UTC),
                            java.sql.Types.TIMESTAMP_WITH_TIMEZONE)
                    .param("id", sendung.id())
                    .update();
            if (gefunden && !sendung.gesendet() && vermerkt == 1) {
                schliesseAb(sendung);
            }
        });
    }

    /** Hat jemand die Datei an der Wühlmaus vorbei geändert, ist sie nicht mehr das, was bestätigt ist. */
    private Path lies(Sendung sendung, Path ziel) throws IOException {
        if (sendung.pfad() == null) {
            throw new IOException("Die Nachricht fehlt");
        }
        try (InputStream inhalt = dateiablage.ablage().lies(new Ablagepfad(sendung.pfad()));
                OutputStream aus = Files.newOutputStream(ziel)) {
            if (!Pruefsumme.uebertrage(inhalt, aus).sha256().equals(sendung.sha256())) {
                throw new IOException("Die Nachricht ist nicht mehr die bestätigte");
            }
        }
        return ziel;
    }

    private static void loesche(@Nullable Path datei) {
        try {
            if (datei != null) {
                Files.deleteIfExists(datei);
            }
        } catch (IOException e) {
            LOG.warn("Eine Zwischendatei ließ sich nicht löschen", e);
        }
    }
}
