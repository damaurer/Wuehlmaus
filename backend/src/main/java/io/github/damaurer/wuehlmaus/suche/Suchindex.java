package io.github.damaurer.wuehlmaus.suche;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart;
import io.github.damaurer.wuehlmaus.auftraege.NeuerAuftrag;
import io.github.damaurer.wuehlmaus.modelle.EingebautesModell;
import io.github.damaurer.wuehlmaus.suche.Abschnitte.Abschnitt;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Berechnet die Vektoren, die noch fehlen oder von einem früheren Modell stammen.
 *
 * <p>Was zu tun ist, steht in der Tabelle {@code abschnitt} und nicht in den Aufträgen. Deshalb
 * scheitert nichts, solange das Modell noch lädt, und ein anderes Modell braucht keinen eigenen Weg.
 */
@Component
class Suchindex implements Auftragsart {

    static final String NAME = "suchindex_ergaenzen";

    private static final Logger LOG = LoggerFactory.getLogger(Suchindex.class);

    /** Erst von allen Dokumenten den Text lesen und erkennen. */
    private static final int VORRANG = 5 * NeuerAuftrag.NORMALER_VORRANG;

    /** Danach kommt anderes an die Reihe, das inzwischen wartet. */
    private static final Duration AM_STUECK = Duration.ofMinutes(3);

    private static final int JE_ABFRAGE = 20;

    private final Abschnitte abschnitte;
    private final EingebautesModell modell;
    private final Auftraege auftraege;
    private final ReentrantLock arbeitet = new ReentrantLock();

    Suchindex(Abschnitte abschnitte, EingebautesModell modell, Auftraege auftraege) {
        this.abschnitte = abschnitte;
        this.modell = modell;
        this.auftraege = auftraege;
    }

    /** Stellt den Auftrag ein, wenn es etwas zu tun gibt. Ohne Modell nicht, dann sieht der Wächter nach. */
    void stosseAn() {
        naechster().ifPresent(auftrag -> {
            if (auftraege.offen(NAME)) {
                // Wartet er noch hinter dem Altbestand, muss ein neues Dokument das nicht.
                auftraege.zieheVor(NAME, auftrag.vorrang());
            } else {
                auftraege.stelleEin(auftrag);
            }
        });
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Text bezeichnung() {
        return Text.von("auftrag.art.suchindexErgaenzen");
    }

    @Override
    public boolean machtPlatz() {
        return true;
    }

    @Override
    public Abschluss fuehreAus(Auftrag auftrag) throws InterruptedException {
        // Zwei gleichzeitig würden dasselbe rechnen.
        if (!arbeitet.tryLock()) {
            return Abschluss.NICHTS;
        }
        try {
            return ergaenze() ? Abschluss.NICHTS : () -> naechster().ifPresent(auftraege::stelleEin);
        } finally {
            arbeitet.unlock();
        }
    }

    /**
     * Speichert jeden Vektor sofort, ein Abbruch kostet also höchstens einen.
     *
     * @return {@code false}, wenn noch etwas übrig ist und das Modell weitermachen kann
     */
    private boolean ergaenze() throws InterruptedException {
        long beginn = System.nanoTime();
        // Seit der letzten Prüfung kann hinter der Adresse ein anderes Modell stehen.
        modell.pruefe();
        while (modell.name().isPresent()) {
            List<Abschnitt> offen = abschnitte.ohneVektor(modell.name().get(), JE_ABFRAGE);
            if (offen.isEmpty()) {
                return true;
            }
            for (Abschnitt abschnitt : offen) {
                if (System.nanoTime() - beginn > AM_STUECK.toNanos()) {
                    return false;
                }
                if (!berechne(abschnitt)) {
                    return true;
                }
            }
        }
        return true;
    }

    /** @return {@code false}, wenn das Modell nicht mehr da ist */
    private boolean berechne(Abschnitt abschnitt) throws InterruptedException {
        for (int versuch = 1; ; versuch++) {
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
            String name = modell.name().orElse(null);
            if (name == null) {
                return false;
            }
            try {
                abschnitte.speichere(abschnitt.id(), modell.berechne(abschnitt.text()));
                return true;
            } catch (EingebautesModell.Gescheitert e) {
                if (Thread.currentThread().isInterrupted() || !modell.pruefe()) {
                    continue; // Oben endet es.
                }
                if (versuch == 2) {
                    // Das Modell arbeitet, nur nicht mit diesem Text. Die übrigen sollen nicht darauf warten.
                    LOG.warn("Für Abschnitt {} ließ sich kein Vektor berechnen", abschnitt.id(), e);
                    abschnitte.vermerkeOhneVektor(abschnitt.id(), name);
                    return true;
                }
            }
        }
    }

    /** Wie eilig er ist, hängt vom nächsten Abschnitt ab. Leer, wenn nichts fehlt oder das Modell nicht bereit ist. */
    private Optional<NeuerAuftrag> naechster() {
        return modell.name()
                .flatMap(name -> abschnitte.ohneVektor(name, 1).stream().findFirst())
                .map(abschnitt -> NeuerAuftrag.fuer(NAME).mitVorrang(VORRANG).fuerAltbestand(abschnitt.altbestand()));
    }
}
