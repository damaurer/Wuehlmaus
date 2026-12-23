package io.github.damaurer.wuehlmaus.suche;

import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import io.github.damaurer.wuehlmaus.suche.Suche.Filter;
import io.github.damaurer.wuehlmaus.suche.Suche.Suchergebnis;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/suche")
class SucheController {

    private final Suche suche;

    SucheController(Suche suche) {
        this.suche = suche;
    }

    /** Ohne Angabe nur in den eigenen Dokumenten. {@code alle} geht vor {@code besitzer}. */
    @GetMapping
    Suchergebnis suche(
            @AuthenticationPrincipal Angemeldet ich,
            @RequestParam String frage,
            @RequestParam(defaultValue = "false") boolean alle,
            @RequestParam(required = false) @Nullable UUID besitzer,
            @RequestParam(required = false) @Nullable Integer jahr,
            @RequestParam(required = false) @Nullable UUID art,
            @RequestParam(required = false) @Nullable UUID absender) {
        UUID vonWem = alle ? null : besitzer == null ? ich.id() : besitzer;
        return suche.suche(ich.id(), frage, new Filter(vonWem, jahr, art, absender));
    }
}
