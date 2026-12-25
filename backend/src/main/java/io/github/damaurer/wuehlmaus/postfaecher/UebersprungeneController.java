package io.github.damaurer.wuehlmaus.postfaecher;

import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import io.github.damaurer.wuehlmaus.postfaecher.Uebersprungene.Absenderregel;
import io.github.damaurer.wuehlmaus.postfaecher.Uebersprungene.NeueAbsenderregel;
import io.github.damaurer.wuehlmaus.postfaecher.Uebersprungene.Uebersprungenseite;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Was aus einem eigenen Postfach nicht eingelesen wurde und welche Absender immer oder nie eingelesen werden. */
@RestController
@RequestMapping("/postfaecher/{id}")
class UebersprungeneController {

    private final Uebersprungene uebersprungene;

    UebersprungeneController(Uebersprungene uebersprungene) {
        this.uebersprungene = uebersprungene;
    }

    /** @param vor Id einer Nachricht, dann kommen nur ältere */
    @GetMapping("/uebersprungen")
    Uebersprungenseite liste(
            @AuthenticationPrincipal Angemeldet ich,
            @PathVariable UUID id,
            @RequestParam(required = false) @Nullable UUID vor) {
        return uebersprungene.liste(ich.id(), id, vor);
    }

    /** Wartet nicht, bis die Nachricht eingelesen ist. */
    @PostMapping("/uebersprungen/{email}/einlesen")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void liesDochEin(@AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id, @PathVariable UUID email) {
        uebersprungene.liesDochEin(ich.id(), id, email);
    }

    @GetMapping("/absender")
    List<Absenderregel> absender(@AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id) {
        return uebersprungene.absender(ich.id(), id);
    }

    @PutMapping("/absender")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void merkeAbsender(
            @AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id, @RequestBody NeueAbsenderregel regel) {
        uebersprungene.merkeAbsender(ich.id(), id, regel);
    }

    @DeleteMapping("/absender/{regel}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void vergissAbsender(@AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id, @PathVariable UUID regel) {
        uebersprungene.vergissAbsender(ich.id(), id, regel);
    }
}
