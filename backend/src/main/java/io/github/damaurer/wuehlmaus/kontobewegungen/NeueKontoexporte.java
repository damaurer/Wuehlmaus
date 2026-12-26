package io.github.damaurer.wuehlmaus.kontobewegungen;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.kontobewegungen.Exportstand.Zustand;
import io.github.damaurer.wuehlmaus.neuigkeiten.Neuigkeitenquelle;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Kommt ein CSV-Export über einen überwachten Ordner, sieht niemand hin. Ohne diese Meldung wüsste keiner, dass die App
 * die Spalten dieser Bank noch nicht kennt.
 */
@Component
class NeueKontoexporte implements Neuigkeitenquelle {

    private final Kontobewegungen kontobewegungen;
    private final Clock uhr;

    NeueKontoexporte(Kontobewegungen kontobewegungen, Clock uhr) {
        this.kontobewegungen = kontobewegungen;
        this.uhr = uhr;
    }

    @Override
    public String art() {
        return "kontoexport";
    }

    @Override
    public Optional<Meldung> meldung(UUID ich, Instant seit) {
        Instant jetzt = uhr.instant();
        long anzahl = kontobewegungen.exporte(ich, Vorfilter.FUER_MICH).stream()
                .filter(stand -> stand.zustand() == Zustand.ZUORDNUNG_FEHLT)
                .filter(stand -> stand.dokument().erstelltAm().isAfter(seit))
                .count();
        return anzahl == 0
                ? Optional.empty()
                : Optional.of(new Meldung(
                        Text.von("neuigkeit.kontoexport", "anzahl", anzahl),
                        "/ueberblick/konten?wer=verantwortlich",
                        jetzt));
    }
}
