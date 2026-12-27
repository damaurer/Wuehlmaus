package io.github.damaurer.wuehlmaus.stammdaten;

import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import io.github.damaurer.wuehlmaus.stammdaten.Angabenvorschlaege.Angabenvorschlag;
import io.github.damaurer.wuehlmaus.stammdaten.Stammdaten.Angabenstand;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Immer nur die eigenen Angaben. Für die anderer Personen gibt es keine Adresse. */
@RestController
class StammdatenController {

    record MeineAngaben(List<Angabenstand> angaben, List<Angabenvorschlag> vorschlaege) {}

    /** @param gueltigAb ohne Angabe ab heute, wenn es davor schon einen Wert gab */
    record NeueAngabe(
            Stammdatenart art,
            String wert,
            @Nullable LocalDate gueltigAb,
            @Nullable LocalDate gueltigBis) {}

    /** @param fakt aus dem {@link Angabenvorschlag} */
    record Vorschlagsentscheidung(Stammdatenart art, UUID fakt, boolean uebernehmen) {}

    private final Stammdaten stammdaten;
    private final Angabenvorschlaege vorschlaege;

    StammdatenController(Stammdaten stammdaten, Angabenvorschlaege vorschlaege) {
        this.stammdaten = stammdaten;
        this.vorschlaege = vorschlaege;
    }

    @GetMapping("/stammdaten")
    MeineAngaben lies(@AuthenticationPrincipal Angemeldet ich) {
        return new MeineAngaben(stammdaten.stand(ich.id()), vorschlaege.liste(ich.id()));
    }

    /** Der bisherige Wert bleibt als früherer stehen. */
    @PostMapping("/stammdaten")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void trageEin(@AuthenticationPrincipal Angemeldet ich, @RequestBody NeueAngabe neu) {
        stammdaten.trageEin(ich.id(), neu.art(), neu.wert(), neu.gueltigAb(), neu.gueltigBis());
    }

    @PostMapping("/stammdaten/vorschlaege")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void entscheide(@AuthenticationPrincipal Angemeldet ich, @RequestBody Vorschlagsentscheidung entscheidung) {
        vorschlaege.entscheide(ich.id(), entscheidung.art(), entscheidung.fakt(), entscheidung.uebernehmen());
    }

    @DeleteMapping("/stammdaten/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void entferne(@AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id) {
        stammdaten.entferne(ich.id(), id);
    }
}
