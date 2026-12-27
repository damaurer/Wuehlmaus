package io.github.damaurer.wuehlmaus.modelle;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.auftraege.Chatvorrang;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.modelle.Einstellung.Schritt;
import io.github.damaurer.wuehlmaus.modelle.Einstellung.Test;
import io.github.damaurer.wuehlmaus.zugaenge.Ausgang;
import io.github.damaurer.wuehlmaus.zugaenge.Zugaenge;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Das eingestellte LLM im laufenden Betrieb.
 *
 * <p>Ein eigener Thread sieht regelmäßig nach, ob der Server erreichbar ist. Alle anderen fragen nur
 * den gemerkten Stand und warten nie. Bereit ist ein LLM erst, wenn es im Verbindungstest geantwortet
 * hat. Der Test startet von selbst nach dem Einstellen, und wenn ein Server zurückkommt, bei dem er
 * noch nicht gelungen ist.
 */
@Component
public class Llm implements SmartLifecycle {

    private static final Logger LOG = LoggerFactory.getLogger(Llm.class);

    enum Zustand {
        NICHT_EINGESTELLT,
        WIRD_GEPRUEFT,
        BEREIT,
        NICHT_BEREIT
    }

    /** Was gerade bekannt ist. {@code laufend} sind die fertigen Schritte eines laufenden Tests. */
    record Stand(
            Zustand zustand,
            @Nullable Text problem,
            @Nullable Einstellung einstellung,
            @Nullable List<Schritt> laufend) {}

    private record Lauf(Thread thread, List<Schritt> schritte) {}

    private final Speicher speicher;
    private final Zugaenge zugaenge;
    private final Ausgang ausgang;
    private final Chatvorrang vorrang;
    private final Ausfall ausfall;
    private final TransactionTemplate transaktion;
    private final Duration pause;
    private final Duration geduld;
    private final Semaphore anstoss = new Semaphore(0);

    private volatile @Nullable Thread thread;

    /** Zählt hoch, wenn sich die Einstellung ändert. Ergebnisse zu einer früheren gelten dann nicht mehr. */
    private int fassung;

    private boolean geladen;
    private @Nullable Einstellung einstellung;
    private @Nullable Verbindung verbindung;
    private boolean erreichbar;
    private @Nullable Text problem;
    private boolean schweigt;
    private @Nullable Lauf lauf;

    Llm(
            Speicher speicher,
            Zugaenge zugaenge,
            Ausgang ausgang,
            Chatvorrang vorrang,
            Ausfall ausfall,
            TransactionTemplate transaktion,
            @Value("${wuehlmaus.llm.nachsehen}") Duration pause,
            @Value("${wuehlmaus.llm.textlaenge-messen}") Duration geduld) {
        this.speicher = speicher;
        this.zugaenge = zugaenge;
        this.ausgang = ausgang;
        this.vorrang = vorrang;
        this.ausfall = ausfall;
        this.transaktion = transaktion;
        this.pause = pause;
        this.geduld = geduld;
    }

    /**
     * Das LLM mit den Angaben, die sein Server versteht. Wartet nicht und fragt den Server nicht.
     * Fällt er während eines Aufrufs aus, wirft dieser eine Ausnahme.
     */
    public synchronized ChatModel modell() throws LlmNichtBereit {
        if (stand().zustand() != Zustand.BEREIT) {
            throw new LlmNichtBereit(hinweis()
                    .orElse(
                            einstellung == null
                                    ? Text.von("llm.nichtEingestellt")
                                    : Text.von("llm.wirdGeradeGeprueft")));
        }
        return verbindung.chatModell(einstellung.test().zusatzangaben());
    }

    /**
     * Lässt das LLM in einem festen Format antworten und wartet darauf. Scheitert das, steht danach fest, ob es
     * ausgefallen ist. So kostet ein Ausfall nur einen Auftrag einen Versuch und nicht alle, die noch warten.
     *
     * @param schema JSON-Schema. Nicht jeder Server hält sich daran, die Antwort ist also immer zu prüfen
     * @return die Antwort, wie sie kam, manchmal leer
     */
    public String antworteImFormat(String anweisung, String text, String schema) throws LlmNichtBereit {
        ChatModel modell = modell();
        try {
            return frage(
                    modell,
                    anweisung,
                    text,
                    ((OpenAiChatOptions) modell.getOptions())
                            .mutate()
                            .outputSchema(schema)
                            .build());
        } catch (RuntimeException e) {
            if (!Thread.currentThread().isInterrupted()) {
                pruefe();
            }
            throw e;
        }
    }

    /** @return die Antwort, wie sie kam, manchmal leer */
    static String frage(ChatModel modell, String anweisung, String text, ChatOptions angaben) {
        ChatResponse antwort =
                modell.call(new Prompt(List.of(new SystemMessage(anweisung), new UserMessage(text)), angaben));
        String inhalt = antwort.getResult() == null
                ? null
                : antwort.getResult().getOutput().getText();
        return inhalt == null ? "" : inhalt;
    }

    /** Wie viele Token das eingestellte LLM laut Verbindungstest auf einmal lesen kann. Leer, wenn unbekannt. */
    public synchronized OptionalInt textlaenge() {
        Test test = einstellung == null ? null : einstellung.test();
        return test == null || test.textlaenge() == 0 ? OptionalInt.empty() : OptionalInt.of(test.textlaenge());
    }

    public boolean bereit() {
        return stand().zustand() == Zustand.BEREIT;
    }

    /** Ob der Verwalter eines angegeben hat, auch wenn es gerade nicht antwortet. */
    public boolean eingestellt() {
        return stand().zustand() != Zustand.NICHT_EINGESTELLT;
    }

    /** Vom Server kommt gar nichts. Der Rechner ist also wohl aus oder schläft. */
    synchronized boolean schweigt() {
        return problem != null && schweigt;
    }

    /** Fragt den Server jetzt und wartet darauf, höchstens wenige Sekunden. */
    void pruefeJetzt() {
        pruefe();
    }

    /** Aufrufen, wenn es nicht geantwortet hat. Dann ist schneller bekannt, ob es ausgefallen ist. */
    public void pruefeGleich() {
        anstoss.release();
    }

    /** Warum das eingestellte LLM nicht zu gebrauchen ist. Leer, wenn keines eingestellt ist. */
    public Optional<Text> hinweis() {
        Stand stand = stand();
        return stand.zustand() == Zustand.NICHT_BEREIT
                ? Optional.of(Text.von("llm.nichtZuGebrauchen").dann(stand.problem()))
                : Optional.empty();
    }

    synchronized Stand stand() {
        List<Schritt> laufend = lauf == null ? null : List.copyOf(lauf.schritte());
        Zustand zustand;
        Text grund = problem;
        if (!geladen) {
            zustand = Zustand.WIRD_GEPRUEFT;
        } else if (einstellung == null) {
            zustand = Zustand.NICHT_EINGESTELLT;
        } else if (problem != null) {
            zustand = Zustand.NICHT_BEREIT;
        } else if (erreichbar
                && einstellung.test() != null
                && einstellung.test().bestanden()) {
            zustand = Zustand.BEREIT;
        } else if (!erreichbar || lauf != null || einstellung.test() == null) {
            zustand = Zustand.WIRD_GEPRUEFT;
        } else {
            zustand = Zustand.NICHT_BEREIT;
            grund = einstellung.test().schritte().getFirst().text();
        }
        return new Stand(zustand, grund, einstellung, laufend);
    }

    /** Nach dem Speichern oder Entfernen aufrufen, wenn die Transaktion abgeschlossen ist. */
    synchronized void neuEingestellt() {
        fassung++;
        brichTestAb();
        geladen = false;
        einstellung = null;
        verbindung = null;
        erreichbar = false;
        problem = null;
        schweigt = false;
        anstoss.release();
    }

    /** Läuft schon ein Test, geht er weiter. */
    synchronized void teste() {
        if (lauf == null && verbindung != null) {
            starteTest();
        }
        anstoss.release();
    }

    @Override
    public synchronized void start() {
        if (thread == null) {
            thread = Thread.ofVirtual().name("llm-pruefung").unstarted(this::laufe);
            thread.start();
        }
    }

    @Override
    public synchronized void stop() {
        if (thread != null) {
            thread.interrupt();
            thread = null;
        }
        brichTestAb();
    }

    @Override
    public boolean isRunning() {
        return thread != null;
    }

    private void laufe() {
        while (thread == Thread.currentThread()) {
            try {
                pruefe();
            } catch (RuntimeException e) {
                // Meist ist die Datenbank kurz weg.
                LOG.error("Das LLM ließ sich nicht prüfen", e);
            }
            try {
                anstoss.tryAcquire(pause.toMillis(), TimeUnit.MILLISECONDS);
                anstoss.drainPermits();
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private void pruefe() {
        siehNach();
        ausfall.vermerke(stand().zustand());
    }

    private void siehNach() {
        int geprueft;
        Verbindung ziel;
        synchronized (this) {
            geprueft = fassung;
            ziel = verbindung;
        }
        if (ziel == null) {
            ziel = lade(geprueft);
        }
        if (ziel == null) {
            return;
        }
        Text neu = null;
        boolean stumm = false;
        try {
            ziel.modelle();
        } catch (RuntimeException e) {
            int status = Stoerung.status(e).orElse(0);
            // Die Liste der Modelle bieten nicht alle Server an, geantwortet hat er trotzdem.
            if (status != 400 && status != 404 && status != 405) {
                neu = Stoerung.text(e, ziel.adresse());
                stumm = Stoerung.schweigt(e);
            }
        }
        vermerke(geprueft, neu, stumm);
    }

    /** @return {@code null}, wenn es nichts zu prüfen gibt */
    private @Nullable Verbindung lade(int geprueft) {
        Einstellung neu = Zugriff.alsDienst(speicher::lies).orElse(null);
        Verbindung ziel = null;
        Text fehlt = null;
        if (neu != null) {
            try {
                String schluessel = neu.zugang() == null
                        ? ""
                        : Zugriff.alsDienst(() -> zugaenge.lies(neu.zugang())).klartext();
                ziel = new Verbindung(neu.adresse(), neu.modell(), schluessel, ausgang.proxy());
            } catch (IllegalStateException e) {
                fehlt = Text.von("llm.schluesselUnlesbar");
            }
        }
        synchronized (this) {
            if (geprueft != fassung) {
                return null;
            }
            geladen = true;
            einstellung = neu;
            verbindung = ziel;
            problem = fehlt;
        }
        return ziel;
    }

    private synchronized void vermerke(int geprueft, @Nullable Text neu, boolean stumm) {
        if (geprueft != fassung || thread == null) {
            return;
        }
        boolean zurueck = neu == null && !erreichbar;
        if (neu != null && problem == null) {
            LOG.warn("Das LLM ist nicht erreichbar, Näheres steht unter „Einstellungen“");
        } else if (neu == null && problem != null) {
            LOG.info("Das LLM ist wieder erreichbar");
        }
        problem = neu;
        schweigt = stumm;
        erreichbar = neu == null;
        Test bisher = einstellung.test();
        if (zurueck && lauf == null && (bisher == null || !bisher.bestanden())) {
            starteTest();
        }
    }

    private void starteTest() {
        int geprueft = fassung;
        Verbindung ziel = verbindung;
        Einstellung zu = einstellung;
        List<Schritt> schritte = new CopyOnWriteArrayList<>();
        Thread neu = Thread.ofVirtual().name("llm-test").unstarted(() -> {
            Test ergebnis = null;
            // Neben dem Einlesen dauerte er auf demselben Gerät ein Vielfaches, und so lange antwortet niemand.
            vorrang.beginne();
            try {
                Test test = new Verbindungstest(ziel, schritte::add, geduld).fuehreAus();
                if (!Thread.currentThread().isInterrupted()) {
                    speichere(zu, test);
                    ergebnis = test;
                }
            } catch (RuntimeException e) {
                LOG.error("Der Verbindungstest ist gescheitert", e);
            } finally {
                vorrang.beende();
                beendeTest(geprueft, ergebnis);
            }
        });
        lauf = new Lauf(neu, schritte);
        neu.start();
    }

    private synchronized void beendeTest(int geprueft, @Nullable Test ergebnis) {
        if (geprueft != fassung) {
            return;
        }
        lauf = null;
        if (ergebnis != null) {
            einstellung = einstellung.mitTest(ergebnis);
        }
        anstoss.release();
    }

    private void speichere(Einstellung zu, Test test) {
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            speicher.sperre();
            speicher.lies().filter(zu::gleichesLlm).ifPresent(aktuell -> speicher.schreibe(aktuell.mitTest(test)));
            return null;
        }));
    }

    private void brichTestAb() {
        if (lauf != null) {
            lauf.thread().interrupt();
            lauf = null;
        }
    }
}
