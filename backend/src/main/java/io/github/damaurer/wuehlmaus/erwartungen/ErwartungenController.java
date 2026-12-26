package io.github.damaurer.wuehlmaus.erwartungen;

import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.erwartungen.Erwartungen.Erwartung;
import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ErwartungenController {

    record Erinnerungswunsch(boolean erinnern) {}

    /** @param tag siehe {@link Erwartung#fehlt} */
    record Ausfall(LocalDate tag, boolean entfallen) {}

    private final Erwartungen erwartungen;

    ErwartungenController(Erwartungen erwartungen) {
        this.erwartungen = erwartungen;
    }

    /** Ohne Angabe nur eigene. {@code alle} geht vor {@code verantwortlich} und das vor {@code besitzer}. */
    @GetMapping("/erwartungen")
    List<Erwartung> liste(
            @AuthenticationPrincipal Angemeldet ich,
            @RequestParam(defaultValue = "false") boolean alle,
            @RequestParam(defaultValue = "false") boolean verantwortlich,
            @RequestParam(required = false) @Nullable UUID besitzer) {
        return erwartungen.liste(ich.id(), Vorfilter.von(ich.id(), alle, verantwortlich, besitzer));
    }

    /** Ob die App melden soll, wenn eines fehlt. Die Nummer ist die eines Dokuments der Reihe. */
    @PutMapping("/erwartungen/{nummer}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void erinnere(
            @AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer, @RequestBody Erinnerungswunsch wunsch) {
        erwartungen.erinnere(ich.id(), nummer, wunsch.erinnern());
    }

    /** Eines ist ausgeblieben, und das ist in Ordnung, oder doch nicht. */
    @PutMapping("/erwartungen/{nummer}/entfallen")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void setzeEntfallen(
            @AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer, @RequestBody Ausfall ausfall) {
        erwartungen.setzeEntfallen(ich.id(), nummer, ausfall.tag(), ausfall.entfallen());
    }
}
