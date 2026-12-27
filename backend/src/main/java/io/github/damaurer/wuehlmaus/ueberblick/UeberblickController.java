package io.github.damaurer.wuehlmaus.ueberblick;

import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import io.github.damaurer.wuehlmaus.ueberblick.Ueberblick.Ueberblicksstand;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class UeberblickController {

    private final Ueberblick ueberblick;

    UeberblickController(Ueberblick ueberblick) {
        this.ueberblick = ueberblick;
    }

    /** Ohne Angabe nur eigene Dokumente. {@code alle} geht vor {@code verantwortlich} und das vor {@code besitzer}. */
    @GetMapping("/ueberblick")
    Ueberblicksstand zeige(
            @AuthenticationPrincipal Angemeldet ich,
            @RequestParam(defaultValue = "false") boolean alle,
            @RequestParam(defaultValue = "false") boolean verantwortlich,
            @RequestParam(required = false) @Nullable UUID besitzer) {
        return ueberblick.zeige(ich.id(), Vorfilter.von(ich.id(), alle, verantwortlich, besitzer));
    }
}
