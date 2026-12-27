package io.github.damaurer.wuehlmaus.sicherung;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart;
import io.github.damaurer.wuehlmaus.auftraege.NeuerAuftrag;
import io.github.damaurer.wuehlmaus.sicherung.Sicherungen.Eingerichtet;
import io.github.damaurer.wuehlmaus.sicherung.Sicherungslauf.Ergebnis;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Sichert jede Nacht. Scheitert es, folgt stündlich ein neuer Versuch, denn oft ist das andere Gerät nur gerade aus.
 *
 * <p>Der Auftrag selbst gilt auch dann als fertig: Was nicht ging, steht in der Tabelle {@code sicherung} und führt
 * von dort zur Warnung.
 */
@Component
class SicherungErstellen implements Auftragsart {

    static final String NAME = "sicherung_erstellen";
    /** Nach dem nächtlichen Abgleich der Dateien um 2 Uhr. */
    static final LocalTime UHRZEIT = LocalTime.of(3, 30);

    private static final Logger LOG = LoggerFactory.getLogger(SicherungErstellen.class);

    private static final String WIEDERHOLUNG = "wiederholung";
    private static final int WIEDERHOLUNGEN = 5;
    private static final Duration PAUSE = Duration.ofHours(1);

    private final Sicherungen sicherungen;
    private final Sicherungslauf lauf;
    private final Auftraege auftraege;
    private final Clock uhr;
    private final ReentrantLock nurEine = new ReentrantLock();

    SicherungErstellen(Sicherungen sicherungen, Sicherungslauf lauf, Auftraege auftraege, Clock uhr) {
        this.sicherungen = sicherungen;
        this.lauf = lauf;
        this.auftraege = auftraege;
        this.uhr = uhr;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Text bezeichnung() {
        return Text.von("auftrag.art.sicherungErstellen");
    }

    @Override
    public Optional<LocalTime> taeglichUm() {
        return Optional.of(UHRZEIT);
    }

    /** Die erste Sicherung vieler Dokumente kann Stunden dauern. */
    @Override
    public Duration hoechstdauer() {
        return Duration.ofHours(24);
    }

    @Override
    public Abschluss fuehreAus(Auftrag auftrag) throws InterruptedException {
        int wiederholung = Integer.parseInt(auftrag.angaben().getOrDefault(WIEDERHOLUNG, "0"));
        Eingerichtet eingerichtet = sicherungen.eingerichtet().orElse(null);
        if (eingerichtet == null || (wiederholung > 0 && inzwischenGelungen()) || !nurEine.tryLock()) {
            return Abschluss.NICHTS;
        }
        try {
            Instant beginn = uhr.instant();
            try {
                Ergebnis ergebnis = lauf.sichere(eingerichtet.kennung());
                LOG.info("Gesichert, mit Dateien aus der Ablage: {}", ergebnis.dateien());
                return () -> sicherungen.vermerke(beginn, null, ergebnis.dateien(), ergebnis.fehlende());
            } catch (SicherungGescheitert e) {
                LOG.error("Die Sicherung ist gescheitert, Näheres steht unter „Einstellungen“", e);
                return () -> {
                    sicherungen.vermerke(beginn, e.grund(), 0, 0);
                    if (wiederholung < WIEDERHOLUNGEN) {
                        wiederhole(wiederholung + 1);
                    }
                };
            }
        } finally {
            nurEine.unlock();
        }
    }

    private boolean inzwischenGelungen() {
        return sicherungen
                .letzterVersuch(false)
                .filter(Sicherungen.Versuch::gelungen)
                .isPresent();
    }

    private void wiederhole(int wiederholung) {
        Instant dann = uhr.instant().plus(PAUSE);
        auftraege.stelleEin(NeuerAuftrag.fuer(NAME)
                .mitAngaben(Map.of(WIEDERHOLUNG, String.valueOf(wiederholung)))
                .fruehestensAm(dann)
                // Auch wenn mehrere Versuche kurz nacheinander scheitern, etwa nach „Jetzt sichern“
                .nurEinmal(NAME + ":" + WIEDERHOLUNG + ":" + dann.truncatedTo(ChronoUnit.HOURS)));
    }
}
