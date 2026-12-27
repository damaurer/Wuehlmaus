package io.github.damaurer.wuehlmaus.betrieb;

import io.github.damaurer.wuehlmaus.betrieb.Geraetepruefung.Befund;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Dass das nur der Verwalter sieht, prüft {@link Geraetepruefung}. */
@RestController
class GeraetController {

    private final Geraetepruefung pruefung;

    GeraetController(Geraetepruefung pruefung) {
        this.pruefung = pruefung;
    }

    @GetMapping("/einrichtung/geraet")
    List<Befund> geraet(HttpServletRequest anfrage) {
        return pruefung.befunde(anfrage.isSecure());
    }
}
