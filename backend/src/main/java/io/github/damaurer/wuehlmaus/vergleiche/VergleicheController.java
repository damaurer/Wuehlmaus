package io.github.damaurer.wuehlmaus.vergleiche;

import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import io.github.damaurer.wuehlmaus.vergleiche.Vergleiche.Dokumentvergleich;
import io.github.damaurer.wuehlmaus.vergleiche.Vergleiche.Vergleichsliste;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class VergleicheController {

    private final Vergleiche vergleiche;

    VergleicheController(Vergleiche vergleiche) {
        this.vergleiche = vergleiche;
    }

    /** Ohne Angabe nur eigene. {@code alle} geht vor {@code verantwortlich} und das vor {@code besitzer}. */
    @GetMapping("/vergleiche")
    Vergleichsliste liste(
            @AuthenticationPrincipal Angemeldet ich,
            @RequestParam(defaultValue = "false") boolean alle,
            @RequestParam(defaultValue = "false") boolean verantwortlich,
            @RequestParam(required = false) @Nullable UUID besitzer) {
        return vergleiche.liste(ich.id(), Vorfilter.von(ich.id(), alle, verantwortlich, besitzer));
    }

    /** Was sich gegenüber dem Vorgänger dieses Dokuments geändert hat und ob sein Vertrag teurer geworden ist. */
    @GetMapping("/dokumente/{nummer}/vergleich")
    Dokumentvergleich zuDokument(@AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer) {
        return vergleiche.zuDokument(ich.id(), nummer);
    }
}
