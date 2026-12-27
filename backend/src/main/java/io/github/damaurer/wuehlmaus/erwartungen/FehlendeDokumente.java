package io.github.damaurer.wuehlmaus.erwartungen;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.erwartungen.Erwartungen.Zustand;
import io.github.damaurer.wuehlmaus.neuigkeiten.Neuigkeitenquelle;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Ein erwartetes Dokument ist ausgeblieben. An jedes erinnert die App einmal. */
@Component
@Order(2)
class FehlendeDokumente implements Neuigkeitenquelle {

    static final String ADRESSE = "/ueberblick/regelmaessig?wer=verantwortlich";

    private final Erwartungen erwartungen;
    private final Clock uhr;

    FehlendeDokumente(Erwartungen erwartungen, Clock uhr) {
        this.erwartungen = erwartungen;
        this.uhr = uhr;
    }

    @Override
    public String art() {
        return "fehlendes_dokument";
    }

    @Override
    public Optional<Meldung> meldung(UUID ich, Instant seit) {
        long anzahl = erwartungen.liste(ich, Vorfilter.FUER_MICH).stream()
                .filter(erwartung -> erwartung.zustand() == Zustand.ERWARTET)
                .flatMap(erwartung ->
                        erwartung.fehlt().stream().map(tag -> Zeitreihe.faellig(tag, erwartung.rhythmus())))
                .filter(tag -> tag.atStartOfDay(uhr.getZone()).toInstant().isAfter(seit))
                .count();
        return anzahl == 0
                ? Optional.empty()
                : Optional.of(new Meldung(Text.von("neuigkeit.fehlt", "anzahl", anzahl), ADRESSE, uhr.instant()));
    }
}
