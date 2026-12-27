package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.dokumente.Verantwortliche.Verantwortungsliste;
import io.github.damaurer.wuehlmaus.dokumente.Verantwortliche.Verantwortungsregel;
import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Wer sich um welche Dokumente kümmert. */
@RestController
@RequestMapping("/verantwortliche")
class VerantwortlicheController {

    /**
     * @param vorher was die Person gerade eingestellt sieht
     * @param bestaetigt sie weiß, welche der Genannten etwas davon nicht sehen dürfen
     */
    record Verantwortungswunsch(
            Verantwortungsregel vorher,
            Verantwortungsregel nachher,
            @Nullable Boolean bestaetigt) {}

    private final Verantwortliche verantwortliche;

    VerantwortlicheController(Verantwortliche verantwortliche) {
        this.verantwortliche = verantwortliche;
    }

    /** Alle Arten und alle Ordner, von denen die Person wissen darf, auch ohne Regel. */
    @GetMapping
    Verantwortungsliste liste(@AuthenticationPrincipal Angemeldet ich) {
        return verantwortliche.liste(ich.id());
    }

    /** Die Antwort 409 fragt nach, wenn Genannte den Ordner nicht sehen dürfen. */
    @PutMapping("/ordner/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void legeFuerOrdnerFest(
            @AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id, @RequestBody Verantwortungswunsch wunsch) {
        verantwortliche.legeFuerOrdnerFest(
                ich.id(), id, wunsch.vorher(), wunsch.nachher(), Boolean.TRUE.equals(wunsch.bestaetigt()));
    }

    /** Nur für den Verwalter. Die Antwort 409 fragt nach, wenn Genannte nicht alle davon sehen dürfen. */
    @PutMapping("/arten/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void legeFuerArtFest(
            @AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id, @RequestBody Verantwortungswunsch wunsch) {
        verantwortliche.legeFuerArtFest(
                ich.id(), id, wunsch.vorher(), wunsch.nachher(), Boolean.TRUE.equals(wunsch.bestaetigt()));
    }
}
