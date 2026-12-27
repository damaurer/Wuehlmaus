package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.dokumente.Papierkorb.Geloeschtes;
import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Hinein kommt ein Dokument mit {@code DELETE /dokumente/{nummer}}. */
@RestController
@RequestMapping("/papierkorb")
class PapierkorbController {

    private final Papierkorb papierkorb;

    PapierkorbController(Papierkorb papierkorb) {
        this.papierkorb = papierkorb;
    }

    /** Nur, was die Person auch zurückholen darf. */
    @GetMapping
    List<Geloeschtes> liste(@AuthenticationPrincipal Angemeldet ich) {
        return papierkorb.liste(ich.id());
    }

    @PostMapping("/{nummer}/wiederherstellung")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void stelleWiederHer(@AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer) {
        papierkorb.stelleWiederHer(ich.id(), nummer);
    }

    /** Für immer. Dateien außerhalb der eigenen Ablage bleiben liegen. */
    @DeleteMapping("/{nummer}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void entferne(@AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer) {
        papierkorb.entferne(ich.id(), nummer);
    }
}
