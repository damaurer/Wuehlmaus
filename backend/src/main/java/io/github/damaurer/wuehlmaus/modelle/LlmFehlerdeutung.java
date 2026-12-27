package io.github.damaurer.wuehlmaus.modelle;

import io.github.damaurer.wuehlmaus.auftraege.Fehlerdeutung;
import io.github.damaurer.wuehlmaus.auftraege.Fehlerursache;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** Sagt der Hintergrundarbeit, wenn es am LLM oder am eingebauten Modell lag. */
@Component
class LlmFehlerdeutung implements Fehlerdeutung {

    @Override
    public Optional<Fehlerursache> deute(Throwable fehler) {
        if (fehler instanceof LlmNichtBereit || Stoerung.ohneAntwort(fehler)) {
            return Optional.of(Fehlerursache.LLM_FEHLT);
        }
        if (Stoerung.vomServer(fehler)) {
            return Optional.of(Fehlerursache.LLM_FEHLER);
        }
        return fehler instanceof EingebautesModell.Gescheitert
                ? Optional.of(Fehlerursache.MODELL_FEHLT)
                : Optional.empty();
    }
}
