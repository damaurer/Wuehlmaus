package io.github.damaurer.wuehlmaus.ablage;

import io.github.damaurer.wuehlmaus.auftraege.Fehlerdeutung;
import io.github.damaurer.wuehlmaus.auftraege.Fehlerursache;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** Sagt der Hintergrundarbeit, wenn ein ganzer Ordner fehlte. */
@Component
class Ablagefehlerdeutung implements Fehlerdeutung {

    @Override
    public Optional<Fehlerursache> deute(Throwable fehler) {
        return fehler instanceof AblageNichtErreichbar ? Optional.of(Fehlerursache.ABLAGE_FEHLT) : Optional.empty();
    }
}
