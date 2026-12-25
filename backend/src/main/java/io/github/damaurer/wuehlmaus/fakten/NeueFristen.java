package io.github.damaurer.wuehlmaus.fakten;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.neuigkeiten.Neuigkeitenquelle;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Schlägt Fristen, die dazukamen, gleich für den Kalender vor. Dort erinnern sie auch, wenn niemand die App öffnet. */
@Component
@Order(1)
class NeueFristen implements Neuigkeitenquelle {

    private final Fristen fristen;
    private final Clock uhr;

    NeueFristen(Fristen fristen, Clock uhr) {
        this.fristen = fristen;
        this.uhr = uhr;
    }

    @Override
    public String art() {
        return "neue_frist";
    }

    @Override
    public Optional<Meldung> meldung(UUID ich, Instant seit) {
        Instant jetzt = uhr.instant();
        int anzahl = fristen.neue(ich, Vorfilter.FUER_MICH, seit).size();
        return anzahl == 0
                ? Optional.empty()
                : Optional.of(new Meldung(
                        Text.von("neuigkeit.neueFrist", "anzahl", anzahl),
                        "/ueberblick/fristen?wer=verantwortlich&neuSeit=" + seit,
                        jetzt));
    }
}
