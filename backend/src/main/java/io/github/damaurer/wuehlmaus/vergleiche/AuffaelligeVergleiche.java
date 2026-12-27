package io.github.damaurer.wuehlmaus.vergleiche;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.neuigkeiten.Neuigkeitenquelle;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Etwas ist deutlich teurer oder billiger als im Vorjahr. Darauf weist die App einmal hin. */
@Component
@Order(2)
class AuffaelligeVergleiche implements Neuigkeitenquelle {

    private final Vergleiche vergleiche;
    private final Clock uhr;

    AuffaelligeVergleiche(Vergleiche vergleiche, Clock uhr) {
        this.vergleiche = vergleiche;
        this.uhr = uhr;
    }

    @Override
    public String art() {
        return "vergleich";
    }

    @Override
    public Optional<Meldung> meldung(UUID ich, Instant seit) {
        long anzahl = vergleiche.neue(ich, Vorfilter.FUER_MICH, seit);
        return anzahl == 0
                ? Optional.empty()
                : Optional.of(new Meldung(
                        Text.von("neuigkeit.vergleich", "anzahl", anzahl),
                        "/ueberblick/vergleich?wer=verantwortlich",
                        uhr.instant()));
    }
}
