package io.github.damaurer.wuehlmaus.postfaecher;

import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.postfaecher.Abholung.Empfaenger;
import io.github.damaurer.wuehlmaus.postfaecher.Abholung.Gescheitert;
import io.github.damaurer.wuehlmaus.postfaecher.Abholung.Nachricht;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Auftrag;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Fehlerart;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Gewuenscht;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Kopf;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Ordnerstand;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Verschluesselung;
import io.github.damaurer.wuehlmaus.postfaecher.Nachrichtenaufnahme.NichtMehrGefragt;
import io.github.damaurer.wuehlmaus.postfaecher.Nachrichtenaufnahme.Postfach;
import io.github.damaurer.wuehlmaus.zugaenge.Zugaenge;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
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

/** Ruft alle eingeschalteten Postfächer regelmäßig ab, jedes höchstens einmal zugleich. */
@Component
class Postfachabruf implements SmartLifecycle {

    private static final Logger LOG = LoggerFactory.getLogger(Postfachabruf.class);

    private static final int GLEICHZEITIG = 2;

    /** Wer sich immer wieder mit einem falschen Passwort meldet, den sperren Anbieter aus. */
    private static final Duration NACH_FALSCHER_ANMELDUNG = Duration.ofHours(6);

    /** Die Uhren von Mailserver und Gerät gehen nicht ganz gleich. */
    private static final Duration SPIELRAUM = Duration.ofMinutes(10);

    private record Faellig(
            Postfach postfach,
            String rechner,
            int port,
            Verschluesselung verschluesselung,
            String benutzer,
            Instant verbundenAm) {}

    private final JdbcClient jdbc;
    private final Abholung abholung;
    private final Nachrichtenaufnahme aufnahme;
    private final Zugaenge zugaenge;
    private final boolean an;
    private final Duration takt;
    private final Duration abstand;

    private final Map<UUID, Thread> laufende = new ConcurrentHashMap<>();
    private final Semaphore plaetze = new Semaphore(GLEICHZEITIG);
    private final Semaphore geaendert = new Semaphore(0);

    private volatile @Nullable Thread thread;

    /**
     * @param an ob es überhaupt einen Abholer gibt
     * @param takt so oft wird nachgesehen, ob ein Postfach an der Reihe ist
     * @param abstand so lange liegt zwischen zwei Abrufen desselben Postfachs
     */
    Postfachabruf(
            JdbcClient jdbc,
            Abholung abholung,
            Nachrichtenaufnahme aufnahme,
            Zugaenge zugaenge,
            @Value("${wuehlmaus.abholer.an}") boolean an,
            @Value("${wuehlmaus.abholer.takt}") Duration takt,
            @Value("${wuehlmaus.abholer.abstand}") Duration abstand) {
        this.jdbc = jdbc;
        this.abholung = abholung;
        this.aufnahme = aufnahme;
        this.zugaenge = zugaenge;
        this.an = an;
        this.takt = takt;
        this.abstand = abstand;
    }

    boolean laeuft(UUID postfach) {
        return laufende.containsKey(postfach);
    }

    /** Sieht sofort nach, ob ein Postfach an der Reihe ist. */
    void siehNach() {
        geaendert.release();
    }

    @Override
    public synchronized void start() {
        if (thread == null) {
            thread = Thread.ofPlatform().daemon().name("postfaecher").unstarted(this::laufe);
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
                    Zugriff.alsDienst(this::faellige).forEach(this::beginne);
                } catch (RuntimeException e) {
                    // Meist ist die Datenbank kurz weg.
                    LOG.error("Die Postfächer ließen sich nicht abfragen", e);
                }
                geaendert.tryAcquire(takt.toMillis(), TimeUnit.MILLISECONDS);
                geaendert.drainPermits();
            }
        } catch (InterruptedException e) {
            // Die Anwendung endet.
        }
    }

    /** Postfächer gesperrter Personen ruhen. */
    private List<Faellig> faellige() {
        if (!an) {
            return List.of();
        }
        return jdbc.sql("""
                        select p.*, q.person_id from postfach p join quelle q on q.id = p.id join person x on x.id = q.person_id
                         where q.aktiv and x.aktiv and p.zugang_id is not null and p.naechster_abruf_am <= now()
                         order by p.naechster_abruf_am
                        """)
                .query((satz, zeile) -> new Faellig(
                        new Postfach(
                                satz.getObject("id", UUID.class),
                                satz.getObject("person_id", UUID.class),
                                satz.getObject("zugang_id", UUID.class)),
                        satz.getString("rechner"),
                        satz.getInt("port"),
                        Verschluesselung.valueOf(
                                satz.getString("verschluesselung").toUpperCase(Locale.ROOT)),
                        satz.getString("benutzer"),
                        satz.getObject("verbunden_am", OffsetDateTime.class).toInstant()))
                .list();
    }

    private void beginne(Faellig faellig) {
        UUID id = faellig.postfach().id();
        Thread neuer = Thread.ofVirtual().name("postfach-" + id).unstarted(() -> {
            try {
                plaetze.acquire();
                try {
                    Zugriff.alsDienst(() -> {
                        rufeAb(faellig);
                        return null;
                    });
                } finally {
                    plaetze.release();
                }
            } catch (InterruptedException e) {
                // Die Anwendung endet.
            } catch (RuntimeException e) {
                LOG.error("Der Abruf eines Postfachs ließ sich nicht vermerken", e);
            } finally {
                laufende.remove(id);
            }
        });
        if (laufende.putIfAbsent(id, neuer) == null) {
            neuer.start();
        }
    }

    private void rufeAb(Faellig faellig) throws InterruptedException {
        Postfach postfach = faellig.postfach();
        String passwort;
        try {
            passwort = zugaenge.lies(postfach.zugang()).klartext();
        } catch (IllegalStateException e) {
            vermerke(postfach, Fehlerart.OHNE_SCHLUESSEL);
            return;
        }
        var auftrag = new Auftrag(
                faellig.rechner(),
                faellig.port(),
                faellig.verschluesselung(),
                faellig.benutzer(),
                passwort,
                faellig.verbundenAm().minus(SPIELRAUM),
                staende(postfach),
                gewuenschte(postfach),
                false);
        try {
            abholung.rufeAb(auftrag, empfaenger(postfach));
            vermerke(postfach, null);
        } catch (Gescheitert e) {
            if (e.getCause() instanceof NichtMehrGefragt) {
                return;
            }
            if (e.art() == Fehlerart.NICHT_GESPEICHERT) {
                LOG.error("Eine Nachricht ließ sich nicht speichern", e);
            } else {
                // Die Ursache kann Angaben des Mailservers enthalten.
                LOG.warn("Ein Postfach ließ sich nicht abrufen: {}", e.art());
            }
            vermerke(postfach, e.art());
        }
    }

    private Empfaenger empfaenger(Postfach postfach) {
        return new Empfaenger() {
            @Override
            public boolean will(Kopf kopf) {
                return aufnahme.will(postfach, kopf);
            }

            @Override
            public void nimm(Kopf kopf, Nachricht nachricht) throws IOException, InterruptedException {
                aufnahme.nimm(postfach, kopf, nachricht);
            }

            @Override
            public void nichtGefunden(Gewuenscht gewuenscht) {
                aufnahme.nichtGefunden(postfach, gewuenscht);
            }

            @Override
            public void stand(Ordnerstand stand) {
                aufnahme.stand(postfach, stand);
            }
        };
    }

    private List<Ordnerstand> staende(Postfach postfach) {
        return jdbc.sql("select name, gueltigkeit, letzte_uid from postfach_ordner where postfach_id = ?")
                .param(postfach.id())
                .query(Ordnerstand.class)
                .list();
    }

    private List<Gewuenscht> gewuenschte(Postfach postfach) {
        return jdbc.sql(
                        "select * from email where postfach_id = ? and uid is not null and wunsch = 'offen' order by id")
                .param(postfach.id())
                .query((satz, zeile) -> new Gewuenscht(
                        satz.getString("schluessel"),
                        new Ordnerstand(satz.getString("ordner"), satz.getLong("gueltigkeit"), satz.getLong("uid")),
                        satz.getString("nachricht_id")))
                .list();
    }

    /** Kam während des Abrufs noch ein Wunsch dazu, folgt der nächste sofort. */
    private void vermerke(Postfach postfach, @Nullable Fehlerart fehler) {
        Duration pause = fehler == Fehlerart.ANMELDUNG ? NACH_FALSCHER_ANMELDUNG : abstand;
        jdbc.sql("""
                        update postfach
                           set naechster_abruf_am = case when :fehler::text is null and exists (
                                     select from email where postfach_id = :id and uid is not null and wunsch = 'offen')
                                   then now() else now() + :sekunden * interval '1 second' end,
                               fehler = :fehler,
                               fehler_seit = case when :fehler::text is not null then coalesce(fehler_seit, now()) end
                         where id = :id and zugang_id = :zugang
                        """)
                .param("sekunden", pause.toSeconds())
                .param("fehler", fehler == null ? null : fehler.name().toLowerCase(Locale.ROOT))
                .param("id", postfach.id())
                .param("zugang", postfach.zugang())
                .update();
        if (fehler == null) {
            jdbc.sql("update quelle set nachgesehen_am = now() where id = ?")
                    .param(postfach.id())
                    .update();
        }
    }
}
