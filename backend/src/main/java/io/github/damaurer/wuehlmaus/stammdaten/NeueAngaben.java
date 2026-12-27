package io.github.damaurer.wuehlmaus.stammdaten;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.neuigkeiten.Neuigkeitenquelle;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** In einem Dokument steht etwas anderes als in den eigenen Angaben, oder die App kennt zum ersten Mal einen Wert. */
@Component
class NeueAngaben implements Neuigkeitenquelle {

    private final Angabenvorschlaege vorschlaege;
    private final Clock uhr;

    NeueAngaben(Angabenvorschlaege vorschlaege, Clock uhr) {
        this.vorschlaege = vorschlaege;
        this.uhr = uhr;
    }

    @Override
    public String art() {
        return "stammdaten";
    }

    @Override
    public Optional<Meldung> meldung(UUID ich, Instant seit) {
        Instant jetzt = uhr.instant();
        List<Boolean> geaendert = vorschlaege.liste(ich).stream()
                .filter(vorschlag -> gelesenAm(vorschlag.fakt()).isAfter(seit))
                .map(vorschlag -> vorschlag.bisher() != null)
                .toList();
        // Dass sich etwas geändert hat, ist wichtiger als weitere erste Vorschläge.
        long aenderungen = geaendert.stream().filter(ja -> ja).count();
        return geaendert.isEmpty()
                ? Optional.empty()
                : Optional.of(new Meldung(
                        aenderungen > 0
                                ? Text.von("neuigkeit.stammdaten.geaendert", "anzahl", aenderungen)
                                : Text.von("neuigkeit.stammdaten", "anzahl", geaendert.size()),
                        "/einstellungen/angaben",
                        jetzt));
    }

    /** Der Zeitpunkt steckt in den ersten 48 Bit jeder Id nach UUID Version 7. */
    private static Instant gelesenAm(UUID fakt) {
        return Instant.ofEpochMilli(fakt.getMostSignificantBits() >>> 16);
    }
}
