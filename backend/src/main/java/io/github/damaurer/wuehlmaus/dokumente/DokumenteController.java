package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokumentliste;
import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/dokumente")
class DokumenteController {

    private final Dokumente dokumente;

    DokumenteController(Dokumente dokumente) {
        this.dokumente = dokumente;
    }

    /** Ohne Angabe nur die eigenen Dokumente. {@code alle} geht vor {@code besitzer}. */
    @GetMapping
    Dokumentliste liste(
            @AuthenticationPrincipal Angemeldet ich,
            @RequestParam(defaultValue = "false") boolean alle,
            @RequestParam(required = false) @Nullable UUID besitzer,
            @RequestParam(defaultValue = "0") int seite) {
        return dokumente.liste(ich.id(), alle ? null : besitzer == null ? ich.id() : besitzer, seite);
    }

    @GetMapping("/{nummer}")
    Dokument finde(@AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer) {
        return dokumente.finde(ich.id(), nummer);
    }
}
