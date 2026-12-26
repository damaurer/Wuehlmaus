package io.github.damaurer.wuehlmaus.erwartungen;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.erwartungen.Erwartungen.Zustand;
import io.github.damaurer.wuehlmaus.neuigkeiten.Neuigkeitenquelle;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Die App hat erkannt, dass etwas regelmäßig kommt, und fragt einmal, ob sie darauf achten soll. */
@Component
class NeueErwartungen implements Neuigkeitenquelle {

    private final Erwartungen erwartungen;
    private final Clock uhr;

    NeueErwartungen(Erwartungen erwartungen, Clock uhr) {
        this.erwartungen = erwartungen;
        this.uhr = uhr;
    }

    @Override
    public String art() {
        return "erwartung";
    }

    @Override
    public Optional<Meldung> meldung(UUID ich, Instant seit) {
        long anzahl = erwartungen.berechne(ich, Vorfilter.FUER_MICH).stream()
                .filter(eine -> eine.erwartung().zustand() == Zustand.VORSCHLAG
                        && eine.seit().isAfter(seit))
                .count();
        return anzahl == 0
                ? Optional.empty()
                : Optional.of(new Meldung(
                        Text.von("neuigkeit.erwartung", "anzahl", anzahl), FehlendeDokumente.ADRESSE, uhr.instant()));
    }
}
