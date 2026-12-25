package io.github.damaurer.wuehlmaus.postfaecher;

import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import io.github.damaurer.wuehlmaus.postfaecher.Postfaecher.Postfachangaben;
import io.github.damaurer.wuehlmaus.postfaecher.Postfaecher.Postfachuebersicht;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Die eigenen Postfächer. An- und abschalten lassen sie sich wie jede Quelle unter {@code /quellen}. */
@RestController
@RequestMapping("/postfaecher")
class PostfaecherController {

    private final Postfaecher postfaecher;

    PostfaecherController(Postfaecher postfaecher) {
        this.postfaecher = postfaecher;
    }

    @GetMapping
    Postfachuebersicht alle(@AuthenticationPrincipal Angemeldet ich) {
        return postfaecher.uebersicht(ich.id());
    }

    /** Dauert, bis sich der Mailserver gemeldet hat. Nimmt er die Anmeldung nicht an, bleibt nichts gespeichert. */
    @PostMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void verbinde(@AuthenticationPrincipal Angemeldet ich, @RequestBody Postfachangaben angaben) {
        postfaecher.verbinde(ich.id(), angaben);
    }

    @PutMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void aendere(@AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id, @RequestBody Postfachangaben angaben) {
        postfaecher.aendere(ich.id(), id, angaben);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void trenne(@AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id) {
        postfaecher.trenne(ich.id(), id);
    }

    /** Beginnt den nächsten Abruf sofort und wartet nicht auf ihn. */
    @PostMapping("/{id}/abruf")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void rufeAb(@AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id) {
        postfaecher.rufeAb(ich.id(), id);
    }
}
