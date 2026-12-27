package io.github.damaurer.wuehlmaus.neuigkeiten;

import io.github.damaurer.wuehlmaus.neuigkeiten.Neuigkeiten.Gesehen;
import io.github.damaurer.wuehlmaus.neuigkeiten.Neuigkeiten.Neuigkeit;
import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/neuigkeiten")
class NeuigkeitenController {

    private final Neuigkeiten neuigkeiten;

    NeuigkeitenController(Neuigkeiten neuigkeiten) {
        this.neuigkeiten = neuigkeiten;
    }

    /** Was seit dem letzten Besuch dazukam, je Art höchstens eine Zeile. Lesen allein ändert nichts daran. */
    @GetMapping
    List<Neuigkeit> liste(@AuthenticationPrincipal Angemeldet ich) {
        return neuigkeiten.liste(ich.id());
    }

    @PostMapping("/gesehen")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void merke(@AuthenticationPrincipal Angemeldet ich, @RequestBody List<Gesehen> gesehen) {
        neuigkeiten.merke(ich.id(), gesehen);
    }
}
