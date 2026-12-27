package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.dokumente.Verlauf.Verlaufsseite;
import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class VerlaufController {

    /** @param sichtBestaetigt die Person weiß, wer das Dokument danach anders sieht als vorher */
    record Verlaufsruecknahme(@Nullable Boolean sichtBestaetigt) {}

    private final Verlauf verlauf;

    VerlaufController(Verlauf verlauf) {
        this.verlauf = verlauf;
    }

    /**
     * Ohne Angabe nur zu den eigenen Dokumenten. {@code alle} geht vor {@code besitzer}, mit {@code dokument} zählt
     * beides nicht.
     *
     * @param vor Id eines Eintrags, dann kommen nur ältere
     */
    @GetMapping("/verlauf")
    Verlaufsseite liste(
            @AuthenticationPrincipal Angemeldet ich,
            @RequestParam(defaultValue = "false") boolean alle,
            @RequestParam(required = false) @Nullable UUID besitzer,
            @RequestParam(required = false) @Nullable Long dokument,
            @RequestParam(defaultValue = "false") boolean nurPersonen,
            @RequestParam(required = false) @Nullable UUID vor) {
        UUID vonWem = alle || dokument != null ? null : besitzer == null ? ich.id() : besitzer;
        return verlauf.liste(ich.id(), vonWem, dokument, nurPersonen, vor);
    }

    /** Die Antwort 409 fragt nach, wenn danach andere das Dokument sehen könnten. */
    @PostMapping("/dokumente/{nummer}/verlauf/{eintrag}/ruecknahme")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void nimmZurueck(
            @AuthenticationPrincipal Angemeldet ich,
            @PathVariable long nummer,
            @PathVariable UUID eintrag,
            @RequestBody Verlaufsruecknahme ruecknahme) {
        verlauf.nimmZurueck(ich.id(), nummer, eintrag, Boolean.TRUE.equals(ruecknahme.sichtBestaetigt()));
    }
}
