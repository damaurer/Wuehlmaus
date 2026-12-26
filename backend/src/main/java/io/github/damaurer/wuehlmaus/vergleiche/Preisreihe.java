package io.github.damaurer.wuehlmaus.vergleiche;

import static java.util.stream.Collectors.counting;
import static java.util.stream.Collectors.groupingBy;

import io.github.damaurer.wuehlmaus.fakten.Vertragsangabe.Takt;
import io.github.damaurer.wuehlmaus.kontobewegungen.Kontobewegungen.Zahlungsausgang;
import java.math.BigDecimal;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Erkennt an regelmäßigen Abbuchungen, ab wann eine höher ist als vorher. */
final class Preisreihe {

    /**
     * @param letzte die letzte zum alten Preis
     * @param erste die erste zum neuen
     * @param beleg erst mit dieser steht es fest
     */
    record Sprung(Takt takt, Zahlungsausgang letzte, Zahlungsausgang erste, Zahlungsausgang beleg) {}

    /**
     * Wie viele Zahlungen zum alten und neuen Preis hintereinander nötig sind. Monatlich schwankt mancher Betrag nur
     * einmal, auf eine zweite jährliche Zahlung zu warten hieße, ein Jahr zu spät zu kommen.
     */
    private enum Abstand {
        MONATLICH(Takt.MONAT, 25, 36, 2, 2),
        VIERTELJAEHRLICH(Takt.QUARTAL, 83, 100, 2, 1),
        HALBJAEHRLICH(Takt.HALBJAHR, 173, 192, 2, 1),
        JAEHRLICH(Takt.JAHR, 345, 385, 1, 1);

        private final Takt takt;
        private final int von;
        private final int bis;
        private final int alte;
        private final int neue;

        Abstand(Takt takt, int von, int bis, int alte, int neue) {
            this.takt = takt;
            this.von = von;
            this.bis = bis;
            this.alte = alte;
            this.neue = neue;
        }
    }

    private Preisreihe() {}

    /**
     * Der letzte Wechsel, falls er nach oben ging.
     *
     * @param zahlungen alle für denselben Vertrag
     */
    static Optional<Sprung> finde(Collection<Zahlungsausgang> zahlungen) {
        List<Zahlungsausgang> alle = zahlungen.stream()
                .sorted(Comparator.comparing(Zahlungsausgang::tag))
                .toList();
        // Eine Nachzahlung zwischen den monatlichen Abschlägen kommt nur einmal vor.
        Map<BigDecimal, Long> anzahl = alle.stream().collect(groupingBy(Zahlungsausgang::betrag, counting()));
        List<Zahlungsausgang> wiederkehrende =
                alle.stream().filter(eine -> anzahl.get(eine.betrag()) > 1).toList();
        return finde(wiederkehrende, Abstand.MONATLICH)
                .or(() -> finde(alle, Abstand.VIERTELJAEHRLICH))
                .or(() -> finde(alle, Abstand.HALBJAEHRLICH))
                .or(() -> finde(alle, Abstand.JAEHRLICH));
    }

    private static Optional<Sprung> finde(List<Zahlungsausgang> reihe, Abstand abstand) {
        if (reihe.isEmpty()) {
            return Optional.empty();
        }
        int erste = reihe.size() - 1;
        while (erste > 0 && gleich(reihe.get(erste - 1), reihe.getLast())) {
            erste--;
        }
        int beginn = erste - abstand.alte;
        if (beginn < 0 || reihe.size() - erste < abstand.neue) {
            return Optional.empty();
        }
        for (int i = beginn + 1; i < reihe.size(); i++) {
            long tage =
                    ChronoUnit.DAYS.between(reihe.get(i - 1).tag(), reihe.get(i).tag());
            if (tage < abstand.von || tage > abstand.bis || i < erste && !gleich(reihe.get(i - 1), reihe.get(i))) {
                return Optional.empty();
            }
        }
        Zahlungsausgang vorher = reihe.get(erste - 1);
        return reihe.get(erste).betrag().compareTo(vorher.betrag()) > 0
                ? Optional.of(new Sprung(abstand.takt, vorher, reihe.get(erste), reihe.get(erste + abstand.neue - 1)))
                : Optional.empty();
    }

    private static boolean gleich(Zahlungsausgang eine, Zahlungsausgang andere) {
        return eine.betrag().compareTo(andere.betrag()) == 0;
    }
}
