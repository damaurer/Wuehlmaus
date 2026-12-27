package io.github.damaurer.wuehlmaus.sicherung;

import io.github.damaurer.wuehlmaus.sicherung.Sicherungen.Sicherungslage;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Dass das nur der Verwalter darf, prüft {@link Sicherungen}. */
@RestController
@RequestMapping("/sicherung")
class SicherungController {

    private final Sicherungen sicherungen;

    SicherungController(Sicherungen sicherungen) {
        this.sicherungen = sicherungen;
    }

    @GetMapping
    Sicherungslage lage() {
        return sicherungen.lage();
    }

    /** Bestätigt den eingestellten Ordner. */
    @PutMapping("/ziel")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void richteEin() {
        sicherungen.richteEin();
    }

    /** Sichert jetzt, ohne auf die Nacht zu warten. */
    @PostMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void beginne() {
        sicherungen.beginne();
    }
}
