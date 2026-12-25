package io.github.damaurer.wuehlmaus.personen;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.HttpStatus;

/**
 * Schützt gegen Durchprobieren: Nach fünf Versuchen für dasselbe Konto wächst die Wartezeit.
 *
 * <p>Gezählt wird je Konto und nicht je Gerät. Adressen lassen sich im WLAN leicht wechseln, und in
 * Docker sehen manche Geräte gleich aus. Wer schon angemeldet ist, bleibt es auch während der
 * Wartezeit. Die Höchstdauer hält den Schaden klein, wenn jemand ein Konto absichtlich sperrt.
 */
class Anmeldebremse {

    private static final int FREI = 5;
    private static final Duration ERSTE_WARTEZEIT = Duration.ofSeconds(30);
    private static final Duration HOECHSTENS = Duration.ofMinutes(5);
    private static final Duration VERGESSEN = Duration.ofHours(1);

    private record Stand(int versuche, Instant letzter, Instant frei) {}

    private final Map<String, Stand> staende = new ConcurrentHashMap<>();
    private final InstantSource uhr;

    Anmeldebremse(InstantSource uhr) {
        this.uhr = uhr;
    }

    /** Zählt schon vor der Prüfung, sonst kämen viele gleichzeitige Versuche durch. */
    void versuch(String konto) {
        Instant vergessen = uhr.instant().minus(VERGESSEN);
        staende.values().removeIf(stand -> stand.letzter().isBefore(vergessen));
        staende.compute(konto, (name, bisher) -> {
            // Erst hier, der Reihe nach. Sonst läge ein gleichzeitiger Versuch scheinbar vor dem bisherigen.
            Instant jetzt = uhr.instant();
            if (bisher != null && jetzt.isBefore(bisher.frei())) {
                throw zuViele(Duration.between(jetzt, bisher.frei()));
            }
            int versuche = bisher == null ? 1 : bisher.versuche() + 1;
            return new Stand(versuche, jetzt, jetzt.plus(wartezeit(versuche)));
        });
    }

    void erfolg(String konto) {
        staende.remove(konto);
    }

    private static Duration wartezeit(int versuche) {
        if (versuche < FREI) {
            return Duration.ZERO;
        }
        Duration dauer = ERSTE_WARTEZEIT.multipliedBy(1L << Math.min(versuche - FREI, 10));
        return dauer.compareTo(HOECHSTENS) > 0 ? HOECHSTENS : dauer;
    }

    private static Abgelehnt zuViele(Duration rest) {
        long sekunden = (rest.toMillis() + 999) / 1000;
        return new Abgelehnt(
                HttpStatus.TOO_MANY_REQUESTS,
                sekunden <= 60
                        ? Text.von("konto.fehler.warteSekunden", "anzahl", sekunden)
                        : Text.von("konto.fehler.warteMinuten", "anzahl", (sekunden + 59) / 60));
    }
}
