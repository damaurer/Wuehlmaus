package io.github.damaurer.wuehlmaus.kaeufe;

import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.kaeufe.Kaeufe.Kauf;
import io.github.damaurer.wuehlmaus.kaeufe.Kaeufe.Kaufangaben;
import io.github.damaurer.wuehlmaus.kaeufe.Kaeufe.Kaufauskunft;
import io.github.damaurer.wuehlmaus.kaeufe.Kaufwuensche.Wunsch;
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
class KaeufeController {

    /**
     * @param name fehlt, wenn gelten soll, was in den Dokumenten steht, ebenso {@code gekauftAm} und {@code garantieBis}.
     *     Zählt alles nur beim Aufnehmen
     */
    record Kaufwunsch(
            Wunsch wunsch,
            @Nullable String name,
            @Nullable LocalDate gekauftAm,
            @Nullable LocalDate garantieBis) {}

    record Unterlagenwunsch(boolean passt) {}

    private final Kaeufe kaeufe;

    KaeufeController(Kaeufe kaeufe) {
        this.kaeufe = kaeufe;
    }

    /** Siehe {@link Vorfilter}. */
    @GetMapping("/kaeufe")
    List<Kauf> liste(
            @AuthenticationPrincipal Angemeldet ich,
            @RequestParam(defaultValue = "false") boolean alle,
            @RequestParam(defaultValue = "false") boolean verantwortlich,
            @RequestParam(required = false) @Nullable UUID besitzer) {
        return kaeufe.liste(ich.id(), Vorfilter.von(ich.id(), alle, verantwortlich, besitzer));
    }

    @GetMapping("/dokumente/{nummer}/kauf")
    Kaufauskunft zu(@AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer) {
        return kaeufe.zu(ich.id(), nummer);
    }

    @PutMapping("/dokumente/{nummer}/kauf")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void entscheide(
            @AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer, @RequestBody Kaufwunsch wunsch) {
        kaeufe.entscheide(
                ich.id(),
                nummer,
                wunsch.wunsch(),
                new Kaufangaben(wunsch.name(), wunsch.gekauftAm(), wunsch.garantieBis()));
    }

    /** Die erste Nummer ist die des Belegs. */
    @PutMapping("/dokumente/{nummer}/kauf/unterlagen/{unterlage}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void setzeUnterlage(
            @AuthenticationPrincipal Angemeldet ich,
            @PathVariable long nummer,
            @PathVariable long unterlage,
            @RequestBody Unterlagenwunsch wunsch) {
        kaeufe.setzeUnterlage(ich.id(), nummer, unterlage, wunsch.passt());
    }
}
