package io.github.damaurer.wuehlmaus.fakten;

import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.fakten.Fristen.Fristart;
import io.github.damaurer.wuehlmaus.fakten.Fristen.Fristenliste;
import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class FristenController {

    private final Fristen fristen;

    FristenController(Fristen fristen) {
        this.fristen = fristen;
    }

    /** Ohne Angabe die aus eigenen Dokumenten. {@code alle} geht vor {@code verantwortlich} und das vor {@code besitzer}. */
    @GetMapping("/fristen")
    Fristenliste liste(
            @AuthenticationPrincipal Angemeldet ich,
            @RequestParam(required = false) @Nullable Fristart art,
            @RequestParam(defaultValue = "false") boolean alle,
            @RequestParam(defaultValue = "false") boolean verantwortlich,
            @RequestParam(required = false) @Nullable UUID besitzer) {
        return fristen.liste(ich.id(), Vorfilter.von(ich.id(), alle, verantwortlich, besitzer), art);
    }
}
