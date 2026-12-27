package io.github.damaurer.wuehlmaus.suche;

import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import io.github.damaurer.wuehlmaus.suche.Suche.Filter;
import io.github.damaurer.wuehlmaus.suche.Suche.Fundstelle;
import io.github.damaurer.wuehlmaus.suche.Suche.Suchergebnis;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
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
        Set<UUID> vonWem = alle ? Set.of() : Set.of(besitzer == null ? ich.id() : besitzer);
        return suche.suche(ich.id(), frage, new Filter(vonWem, menge(jahr), menge(art), Set.of(), menge(absender)));
    }

    private static <T> Set<T> menge(@Nullable T angabe) {
        return angabe == null ? Set.of() : Set.of(angabe);
    }

    /** Wo die Antwort in diesem Dokument stehen könnte, zum Hinspringen und Markieren. */
    @GetMapping("/{nummer}")
    List<Fundstelle> fundstellen(
            @AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer, @RequestParam String frage) {
        return suche.fundstellen(ich.id(), nummer, frage);
    }
}
