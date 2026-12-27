package io.github.damaurer.wuehlmaus.einlesen;

import io.github.damaurer.wuehlmaus.einlesen.Einlesestand.Gescheiterte;
import io.github.damaurer.wuehlmaus.einlesen.Einlesestand.Stand;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/einlesen")
class EinlesenController {

    private final Einlesestand einlesestand;

    EinlesenController(Einlesestand einlesestand) {
        this.einlesestand = einlesestand;
    }

    @GetMapping("/stand")
    Stand stand() {
        return einlesestand.stand();
    }

    @GetMapping("/gescheitert")
    Gescheiterte gescheiterte(@RequestParam(defaultValue = "0") int seite) {
        return einlesestand.gescheiterte(seite);
    }

    @PostMapping("/gescheitert/{id}/versuch")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void versucheErneut(@PathVariable UUID id) {
        einlesestand.versucheErneut(id);
    }
}
