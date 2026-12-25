package io.github.damaurer.wuehlmaus.postfaecher;

import io.github.damaurer.wuehlmaus.auftraege.Chatvorrang;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.postfaecher.Abholung.Empfaenger;
import io.github.damaurer.wuehlmaus.postfaecher.Abholung.Gescheitert;
import io.github.damaurer.wuehlmaus.postfaecher.Abholung.Nachricht;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Aelterestand;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Antwort;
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
import org.springframework.util.unit.DataSize;

/** Ruft alle eingeschalteten Postfächer regelmäßig ab, jedes höchstens einmal zugleich. */
@Component
class Postfachabruf implements SmartLifecycle {

    private static final Logger LOG = LoggerFactory.getLogger(Postfachabruf.class);

    private static final int GLEICHZEITIG = 2;

    /** Wer sich immer wieder mit einem falschen Passwort meldet, den sperren Anbieter aus. */
    private static final Duration NACH_FALSCHER_ANMELDUNG = Duration.ofHours(6);

    /** So oft sieht das Nachholen nach, ob im Chat noch jemand wartet. */
    private static final Duration CHAT_NACHFRAGE = Duration.ofMillis(200);

    /** Die Uhren von Mailserver und Gerät gehen nicht ganz gleich. */
    private static final Duration SPIELRAUM = Duration.ofMinutes(10);

    private record Faellig(
            Postfach postfach,
            String rechner,
            int port,
            Verschluesselung verschluesselung,
            String benutzer,
            Instant verbundenAm,
            OffsetDateTime geplant,
            Aeltere aeltere) {}

    /**
     * @param bis was danach ankam, ist gelesen
     * @param dran ob mit diesem Abruf ein weiterer Schub kommt
     */
    private record Aeltere(Instant bis, boolean fertig, boolean dran) {}

    private final JdbcClient jdbc;
    private final Abholung abholung;
    private final Nachrichtenaufnahme aufnahme;
    private final Zugaenge zugaenge;
    private final boolean an;
    private final Duration takt;
    private final Duration abstand;
    private final Chatvorrang chatvorrang;
    private final DataSize aeltereJeTag;

    private final Map<UUID, Thread> laufende = new ConcurrentHashMap<>();
    private final Semaphore plaetze = new Semaphore(GLEICHZEITIG, true);
    private final Semaphore geaendert = new Semaphore(0);

    private volatile @Nullable Thread thread;

    /**
     * @param an ob es überhaupt einen Abholer gibt
     * @param takt so oft wird nachgesehen, ob ein Postfach an der Reihe ist
     * @param abstand so lange liegt zwischen zwei Abrufen desselben Postfachs
     * @param aeltereJeTag so viel darf das Nachholen älterer Nachrichten aus einem Postfach laden
     */
    Postfachabruf(
            JdbcClient jdbc,
            Abholung abholung,
            Nachrichtenaufnahme aufnahme,
            Zugaenge zugaenge,
            Chatvorrang chatvorrang,
            @Value("${wuehlmaus.abholer.an}") boolean an,
            @Value("${wuehlmaus.abholer.takt}") Duration takt,
            @Value("${wuehlmaus.abholer.abstand}") Duration abstand,
            @Value("${wuehlmaus.abholer.aeltere-je-tag}") DataSize aeltereJeTag) {
        this.chatvorrang = chatvorrang;
        this.aeltereJeTag = aeltereJeTag;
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
                        select p.*, q.person_id, not p.aeltere_angehalten and p.aeltere_fertig_am is null
                                                 and p.aeltere_weiter_am <= now() as aeltere_dran
                          from postfach p join quelle q on q.id = p.id join person x on x.id = q.person_id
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
                        satz.getObject("verbunden_am", OffsetDateTime.class).toInstant(),
                        satz.getObject("naechster_abruf_am", OffsetDateTime.class),
                        new Aeltere(
                                satz.getObject("aeltere_bis", OffsetDateTime.class)
                                        .toInstant(),
                                satz.getObject("aeltere_fertig_am") != null,
                                satz.getBoolean("aeltere_dran"))))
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
            vermerke(faellig, Fehlerart.OHNE_SCHLUESSEL, 0);
            return;
        }
        var empfang = new Empfang(postfach, faellig.aeltere().bis());
        var auftrag = new Auftrag(
                faellig.rechner(),
                faellig.port(),
                faellig.verschluesselung(),
                faellig.benutzer(),
                passwort,
                neuAb(faellig),
                staende(postfach),
                gewuenschte(postfach),
                faellig.aeltere().dran() ? faellig.aeltere().bis() : null,
                false);
        try {
            abholung.rufeAb(auftrag, empfang);
            vermerke(faellig, null, empfang.aeltereBytes);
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
            vermerke(faellig, e.art(), empfang.aeltereBytes);
        }
    }

    /**
     * Was neu in einen Ordner kommt und danach beim Server ankam, wird gleich gelesen. Dazu gehört, was jemand aus noch
     * nicht nachgeholten Ordnern oder dem Papierkorb hierher verschiebt. Alles davor kommt mit den älteren.
     */
    private static Instant neuAb(Faellig faellig) {
        if (faellig.aeltere().fertig()) {
            return Instant.EPOCH.plus(Duration.ofDays(2));
        }
        Instant verbunden = faellig.verbundenAm().minus(SPIELRAUM);
        Instant aeltere = faellig.aeltere().bis();
        return aeltere.isBefore(verbunden) ? aeltere : verbunden;
    }

    private final class Empfang implements Empfaenger {

        private final Postfach postfach;
        private Instant aeltereBis;
        private long aeltereBytes;

        Empfang(Postfach postfach, Instant aeltereBis) {
            this.postfach = postfach;
            this.aeltereBis = aeltereBis;
        }

        @Override
        public Antwort will(Kopf kopf) throws InterruptedException {
            while (kopf.aelter() && chatvorrang.gilt()) {
                Thread.sleep(CHAT_NACHFRAGE);
            }
            Antwort antwort = aufnahme.will(postfach, kopf);
            if (kopf.aelter() && antwort == Antwort.HOLEN) {
                aeltereBytes += Math.max(kopf.groesse(), 0);
            }
            return antwort;
        }

        @Override
        public void nimm(Kopf kopf, Nachricht nachricht) throws IOException, InterruptedException {
            aufnahme.nimm(postfach, kopf, nachricht);
        }

        @Override
        public void unlesbar(Kopf kopf) {
            aufnahme.unlesbar(postfach, kopf);
        }

        @Override
        public void nichtGefunden(Gewuenscht gewuenscht) {
            aufnahme.nichtGefunden(postfach, gewuenscht);
        }

        @Override
        public void stand(Ordnerstand stand) {
            aufnahme.stand(postfach, stand);
        }

        @Override
        public void ordnerFehlt(String name) {
            aufnahme.ordnerFehlt(postfach, name);
        }

        @Override
        public void aeltere(Aelterestand stand) {
            aufnahme.aeltere(postfach, aeltereBis, stand);
            aeltereBis = stand.bis();
        }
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

    /**
     * Wollte währenddessen jemand einen weiteren Abruf, folgt er sofort.
     *
     * @param aeltereBytes so viel hat ein Schub älterer Nachrichten geladen. Danach richtet sich die Pause bis zum
     *     nächsten
     */
    private void vermerke(Faellig faellig, @Nullable Fehlerart fehler, long aeltereBytes) {
        Postfach postfach = faellig.postfach();
        Duration pause = fehler == Fehlerart.ANMELDUNG ? NACH_FALSCHER_ANMELDUNG : abstand;
        jdbc.sql("""
                        update postfach
                           set naechster_abruf_am = case
                                 when naechster_abruf_am <> :geplant then naechster_abruf_am
                                 when :fehler::text is null and aeltere_fertig_am is null and not aeltere_angehalten
                                   then least(now() + :sekunden * interval '1 second',
                                              greatest(aeltere_weiter_am, now() + :warten * interval '1 second'))
                                 else now() + :sekunden * interval '1 second' end,
                               aeltere_weiter_am = greatest(aeltere_weiter_am, now() + :warten * interval '1 second'),
                               fehler = :fehler,
                               fehler_seit = case when :fehler::text is not null then coalesce(fehler_seit, now()) end
                         where id = :id and zugang_id = :zugang
                        """)
                .param("geplant", faellig.geplant())
                .param("sekunden", pause.toSeconds())
                .param("warten", aeltereBytes * Duration.ofDays(1).toSeconds() / aeltereJeTag.toBytes())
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
