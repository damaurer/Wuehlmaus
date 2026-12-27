package io.github.damaurer.wuehlmaus.aktionen;

import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/aktionen")
@ResponseStatus(HttpStatus.NO_CONTENT)
class AktionenController {

    record Bestaetigung(String pruefwert) {}

    private final Aktionen aktionen;

    AktionenController(Aktionen aktionen) {
        this.aktionen = aktionen;
    }

    @PostMapping("/{id}/ausfuehrung")
    void fuehreAus(
            @AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id, @RequestBody Bestaetigung bestaetigung) {
        aktionen.fuehreAus(ich.id(), id, bestaetigung.pruefwert());
    }

    @PostMapping("/{id}/ablehnung")
    void lehneAb(@AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id) {
        aktionen.lehneAb(ich.id(), id);
    }

    @PostMapping("/{id}/ruecknahme")
    void nimmZurueck(@AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id) {
        aktionen.nimmZurueck(ich.id(), id);
    }
}
