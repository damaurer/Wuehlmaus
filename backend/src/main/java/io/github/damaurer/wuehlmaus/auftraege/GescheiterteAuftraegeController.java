package io.github.damaurer.wuehlmaus.auftraege;

import io.github.damaurer.wuehlmaus.auftraege.GescheiterteAuftraege.Auftragsliste;
import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/auftraege/gescheitert")
class GescheiterteAuftraegeController {

    /** @param anzahl so viele laufen jetzt noch einmal */
    record Wiederholt(int anzahl) {}

    private final GescheiterteAuftraege gescheiterte;

    GescheiterteAuftraegeController(GescheiterteAuftraege gescheiterte) {
        this.gescheiterte = gescheiterte;
    }

    @GetMapping
    Auftragsliste uebersicht(@RequestParam(defaultValue = "0") int seite) {
        return gescheiterte.uebersicht(seite);
    }

    @PostMapping("/versuch")
    Wiederholt wiederholeAlle(@AuthenticationPrincipal Angemeldet ich, @RequestParam String art) {
        return new Wiederholt(gescheiterte.wiederholeAlle(ich.id(), art));
    }

    @PostMapping("/{id}/versuch")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void wiederhole(@AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id) {
        gescheiterte.wiederhole(ich.id(), id);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void verwirf(@AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id) {
        gescheiterte.verwirf(ich.id(), id);
    }
}
