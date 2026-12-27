package io.github.damaurer.wuehlmaus.modelle;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.modelle.Weckspeicher.Anlass;
import io.github.damaurer.wuehlmaus.modelle.Weckspeicher.Ergebnis;
import io.github.damaurer.wuehlmaus.modelle.Weckspeicher.Verlauf;
import io.github.damaurer.wuehlmaus.modelle.Weckspeicher.Versuch;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Schaltet den PC mit dem LLM ein, wenn er schläft: sofort für eine Frage im Chat, für wartende Arbeit erst, wenn
 * genug zusammengekommen ist. Wacht er nicht auf, kommt der nächste Versuch erst nach einer Pause.
 *
 * <p>Ob er schläft, sagt {@link Llm#schweigt}. Ausschalten kann die App ihn nicht, das macht er selbst. Wann er wach
 * bleiben soll, sagt ihm {@link Wachhalten}.
 */
@Component
public class Weckdienst implements SmartLifecycle {

    private static final Logger LOG = LoggerFactory.getLogger(Weckdienst.class);

    /** Das Signal kann verloren gehen, und manche Karten hören es erst, wenn der PC ganz eingeschlafen ist. */
    private static final Duration WIEDERHOLEN = Duration.ofSeconds(20);

    /**
     * Ein Versuch, der noch läuft oder gerade endete.
     *
     * @param bereit ob das LLM jetzt antwortet, sobald das feststeht
     */
    public record Weckruf(Instant beginn, Instant bis, CompletableFuture<Boolean> bereit) {}

    /**
     * Der PC schläft oder fährt hoch. Das ist kein Ausfall.
     *
     * @param faehrtHoch er wurde gerade geweckt
     * @param weckenAb so viele wartende Dokumente wecken ihn. Fehlt, wenn wartende Arbeit das nicht soll
     * @param taeglichUm Uhrzeit wie 18:00, zu der ihn schon ein wartendes Dokument weckt
     */
    public record LlmPc(
            boolean faehrtHoch,
            @Nullable Integer weckenAb,
            @Nullable String taeglichUm) {}

    private record Lauf(Weckruf ruf, Thread thread) {}

    private final Llm llm;
    private final Wecksignal signal;
    private final Weckspeicher speicher;
    private final Auftraege auftraege;
    private final Clock uhr;
    private final Duration nachsehen;
    private final Duration pause;
    private final Duration abfragen;

    private volatile @Nullable Thread thread;
    private boolean geladen;
    private @Nullable Weckeinstellung einstellung;
    private Verlauf verlauf = Verlauf.LEER;
    private @Nullable Lauf lauf;
    private volatile boolean ohneWecker;

    Weckdienst(
            Llm llm,
            Wecksignal signal,
            Weckspeicher speicher,
            Auftraege auftraege,
            Clock uhr,
            @Value("${wuehlmaus.wecken.nachsehen}") Duration nachsehen,
            @Value("${wuehlmaus.wecken.pause}") Duration pause,
            @Value("${wuehlmaus.wecken.abfragen}") Duration abfragen) {
        this.llm = llm;
        this.signal = signal;
        this.speicher = speicher;
        this.auftraege = auftraege;
        this.uhr = uhr;
        this.nachsehen = nachsehen;
        this.pause = pause;
        this.abfragen = abfragen;
    }

    /** Ob der PC gerade hochfährt oder eine Frage ihn jetzt wecken würde. */
    public synchronized boolean kannWecken() {
        return lauf != null || einstellung != null && llm.schweigt() && !pausiert();
    }

    /** Ob ein LLM, das nicht antwortet, vielleicht nur geweckt werden muss. */
    public synchronized boolean eingerichtet() {
        return einstellung != null;
    }

    /**
     * Weckt den PC, wenn er schläft. Fährt er schon hoch, gilt derselbe Versuch für alle. Fragt den Server dafür noch
     * einmal, das dauert höchstens wenige Sekunden.
     *
     * @return leer, wenn Wecken nicht hilft oder noch Pause ist
     */
    public Optional<Weckruf> weckeFuerFrage() {
        if (!eingerichtet()) {
            return Optional.empty();
        }
        if (llm.bereit()) {
            llm.pruefeJetzt(); // Es hat gerade nicht geantwortet, der gemerkte Stand ist also zu alt.
        }
        synchronized (this) {
            return kannWecken() ? Optional.of(wecke(Anlass.FRAGE)) : Optional.empty();
        }
    }

    /** Leer, wenn der PC nicht einfach nur schläft, also auch nach einem gescheiterten Versuch. */
    public synchronized Optional<LlmPc> schlaeft() {
        boolean faehrtHoch = lauf != null;
        if (einstellung == null || !faehrtHoch && (!llm.schweigt() || verlauf.vergebensSeit() != null)) {
            return Optional.empty();
        }
        LocalTime taeglichUm = einstellung.taeglichUm();
        return Optional.of(
                new LlmPc(faehrtHoch, einstellung.abDokumenten(), taeglichUm == null ? null : taeglichUm.toString()));
    }

    synchronized boolean faehrtHoch() {
        return lauf != null;
    }

    /** Was das Wecken verhindert, obwohl es eingestellt ist. */
    public synchronized Optional<Text> hinweis() {
        return einstellung != null && ohneWecker ? Optional.of(Text.von("llmPc.ohneWecker")) : Optional.empty();
    }

    synchronized boolean wecktFuerAufgaben() {
        return einstellung != null && einstellung.fuerAufgaben();
    }

    /** Seit wann das LLM fehlt, obwohl sein Rechner geweckt wurde oder schon wach ist. */
    synchronized Optional<Instant> vergebensSeit() {
        return Optional.ofNullable(verlauf.vergebensSeit());
    }

    synchronized @Nullable Versuch letzter() {
        return verlauf.letzter();
    }

    /** Weckt auch in der Pause und wenn der PC schon wach ist. Läuft schon ein Versuch, geht der weiter. */
    synchronized void teste() {
        if (einstellung != null) {
            wecke(Anlass.TEST);
        }
    }

    /** Nach dem Speichern oder Entfernen aufrufen, wenn die Transaktion abgeschlossen ist. */
    synchronized void neuEingestellt() {
        brichAb();
        geladen = false;
        einstellung = null;
        verlauf = Verlauf.LEER;
        lade();
        Thread.ofVirtual().name("wecker-pruefung").start(this::pruefeWecker);
    }

    @Override
    public synchronized void start() {
        if (thread == null) {
            thread = Thread.ofVirtual().name("wecken").unstarted(this::laufe);
            thread.start();
        }
    }

    @Override
    public synchronized void stop() {
        if (thread != null) {
            thread.interrupt();
            thread = null;
        }
        brichAb();
    }

    @Override
    public boolean isRunning() {
        return thread != null;
    }

    private void laufe() {
        while (thread == Thread.currentThread()) {
            try {
                siehNach();
            } catch (RuntimeException e) {
                // Meist ist die Datenbank kurz weg.
                LOG.error("Ob der LLM-PC zu wecken ist, ließ sich nicht prüfen", e);
            }
            try {
                Thread.sleep(nachsehen);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    void siehNach() {
        lade();
        pruefeWecker();
        if (!eingerichtet()) {
            return;
        }
        long warten = Zugriff.alsDienst(auftraege::wartenAufDasLlm);
        synchronized (this) {
            if (einstellung == null || lauf != null) {
                return;
            }
            vermerkeAusfall();
            if (!einstellung.fuerAufgaben()) {
                return;
            }
            ZonedDateTime jetzt = uhr.instant().atZone(uhr.getZone());
            boolean termin = !jetzt.toLocalTime().isBefore(einstellung.taeglichUm())
                    && !jetzt.toLocalDate().equals(verlauf.letzterTermin());
            if (termin && (warten == 0 || llm.bereit())) {
                termin = false;
                erledigeTermin(jetzt.toLocalDate());
            }
            if ((termin || warten >= einstellung.abDokumenten())
                    && kannWecken()
                    && !einstellung.ruht(jetzt.toLocalTime())) {
                wecke(Anlass.AUFGABEN);
            }
        }
    }

    private synchronized void lade() {
        if (!geladen) {
            einstellung = Zugriff.alsDienst(speicher::lies).orElse(null);
            verlauf = Zugriff.alsDienst(speicher::verlauf);
            geladen = true;
        }
    }

    private void pruefeWecker() {
        ohneWecker = eingerichtet() && !signal.moeglich();
    }

    /** Ein schlafender PC fehlt nicht. Einer, der wach ist und nicht antwortet, schon. */
    private void vermerkeAusfall() {
        boolean fehlt = verlauf.vergebensSeit() != null;
        boolean gescheitert = verlauf.letzter() != null && verlauf.letzter().gescheitert();
        if (fehlt && (llm.bereit() || llm.schweigt() && !gescheitert)) {
            merke(new Verlauf(verlauf.letzter(), verlauf.letzterTermin(), null));
        } else if (!fehlt && llm.hinweis().isPresent() && !llm.schweigt()) {
            merke(new Verlauf(verlauf.letzter(), verlauf.letzterTermin(), uhr.instant()));
        }
    }

    private void erledigeTermin(LocalDate tag) {
        merke(new Verlauf(verlauf.letzter(), tag, verlauf.vergebensSeit()));
    }

    private void merke(Verlauf neu) {
        verlauf = neu;
        Zugriff.alsDienst(() -> {
            speicher.schreibe(neu);
            return null;
        });
    }

    private boolean pausiert() {
        Versuch letzter = verlauf.letzter();
        return letzter != null
                && letzter.gescheitert()
                && uhr.instant().isBefore(letzter.endeAm().plus(pause));
    }

    private Weckruf wecke(Anlass anlass) {
        if (lauf != null) {
            return lauf.ruf();
        }
        Weckeinstellung zu = einstellung;
        Instant beginn = uhr.instant();
        Weckruf ruf = new Weckruf(beginn, beginn.plus(zu.hoechstens()), new CompletableFuture<>());
        Thread arbeit = Thread.ofVirtual().name("wecken-versuch").unstarted(() -> versuche(zu, ruf));
        lauf = new Lauf(ruf, arbeit);
        verlauf = new Verlauf(
                new Versuch(anlass, Ergebnis.LAEUFT, beginn, ruf.bis(), false, null, null),
                verlauf.letzterTermin(),
                verlauf.vergebensSeit());
        arbeit.start();
        return ruf;
    }

    private void versuche(Weckeinstellung zu, Weckruf ruf) {
        Ergebnis ergebnis = Ergebnis.KEINE_ANTWORT;
        try {
            ergebnis = warteAufDasLlm(zu, ruf);
        } catch (InterruptedException e) {
            // Die Einstellung hat sich geändert, oder das Backend stoppt. Dann zählt das Ergebnis nicht mehr.
        } catch (RuntimeException e) {
            LOG.error("Der LLM-PC ließ sich nicht wecken", e);
        } finally {
            beende(ruf, ergebnis);
        }
    }

    private Ergebnis warteAufDasLlm(Weckeinstellung zu, Weckruf ruf) throws InterruptedException {
        llm.pruefeJetzt();
        boolean wach = !llm.schweigt();
        if (wach) {
            vermerkeWach(ruf, true);
        }
        Instant naechstesSignal = ruf.beginn();
        while (gilt(ruf)) {
            if (llm.bereit()) {
                return Ergebnis.BEREIT;
            }
            Instant jetzt = uhr.instant();
            if (!jetzt.isBefore(ruf.bis())) {
                return wach ? Ergebnis.OHNE_LLM : Ergebnis.KEINE_ANTWORT;
            }
            if (!wach && !jetzt.isBefore(naechstesSignal)) {
                naechstesSignal = jetzt.plus(WIEDERHOLEN);
                switch (signal.sende(zu.mac())) {
                    case OHNE_WECKER -> {
                        return Ergebnis.OHNE_WECKER;
                    }
                    case OHNE_NETZ -> {
                        return Ergebnis.OHNE_NETZ;
                    }
                    case GESENDET -> {}
                }
            }
            Thread.sleep(abfragen);
            llm.pruefeJetzt();
            if (!wach && !llm.schweigt()) {
                wach = true;
                vermerkeWach(ruf, false);
            }
        }
        return Ergebnis.KEINE_ANTWORT;
    }

    private synchronized boolean gilt(Weckruf ruf) {
        return lauf != null && lauf.ruf() == ruf;
    }

    private synchronized void vermerkeWach(Weckruf ruf, boolean schon) {
        if (gilt(ruf)) {
            Versuch bisher = verlauf.letzter();
            verlauf = new Verlauf(
                    new Versuch(
                            bisher.anlass(),
                            bisher.ergebnis(),
                            bisher.beginn(),
                            bisher.bis(),
                            schon,
                            uhr.instant(),
                            null),
                    verlauf.letzterTermin(),
                    verlauf.vergebensSeit());
        }
    }

    private void beende(Weckruf ruf, Ergebnis ergebnis) {
        try {
            synchronized (this) {
                if (!gilt(ruf)) {
                    return;
                }
                lauf = null;
                Versuch bisher = verlauf.letzter();
                Instant jetzt = uhr.instant();
                Versuch fertig = new Versuch(
                        bisher.anlass(),
                        ergebnis,
                        bisher.beginn(),
                        bisher.bis(),
                        bisher.schonWach(),
                        bisher.wachAm(),
                        jetzt);
                Instant vergebensSeit = verlauf.vergebensSeit();
                merke(new Verlauf(
                        fertig,
                        verlauf.letzterTermin(),
                        !fertig.gescheitert() ? null : vergebensSeit == null ? jetzt : vergebensSeit));
                LOG.info("Der LLM-PC sollte aufwachen, Ergebnis: {}", ergebnis);
            }
        } finally {
            ruf.bereit().complete(ergebnis == Ergebnis.BEREIT);
        }
    }

    private void brichAb() {
        if (lauf != null) {
            lauf.thread().interrupt();
            lauf.ruf().bereit().complete(false);
            lauf = null;
        }
    }
}
