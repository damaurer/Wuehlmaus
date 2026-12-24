package io.github.damaurer.wuehlmaus.einrichtung;

import io.github.damaurer.wuehlmaus.einrichtung.Einrichtung.Fortschritt;
import io.github.damaurer.wuehlmaus.einrichtung.Einrichtungsschritt.Art;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Dass das nur der Verwalter darf, prüft {@link Einrichtung}. */
@RestController
@RequestMapping("/einrichtung")
class EinrichtungController {

    private final Einrichtung einrichtung;

    EinrichtungController(Einrichtung einrichtung) {
        this.einrichtung = einrichtung;
    }

    @GetMapping
    Fortschritt fortschritt() {
        return einrichtung.fortschritt();
    }

    @PostMapping("/{art}/bestaetigung")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void bestaetige(@PathVariable Art art) {
        einrichtung.bestaetige(art);
    }

    @PostMapping("/{art}/ueberspringen")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void ueberspringe(@PathVariable Art art) {
        einrichtung.ueberspringe(art);
    }

    @PostMapping("/abschluss")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void schliesseAb() {
        einrichtung.schliesseAb();
    }
}
