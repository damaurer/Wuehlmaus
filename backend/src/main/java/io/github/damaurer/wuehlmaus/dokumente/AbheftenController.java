package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.dokumente.Abheften.Abheftliste;
import io.github.damaurer.wuehlmaus.dokumente.Abheften.Blatt;
import io.github.damaurer.wuehlmaus.dokumente.Papieroriginale.Originalzustand;
import io.github.damaurer.wuehlmaus.dokumente.Papierregeln.Papierregel;
import io.github.damaurer.wuehlmaus.dokumente.Papierregeln.Papierwunsch;
import io.github.damaurer.wuehlmaus.dokumente.Papierregeln.Regelbesitz;
import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import java.util.List;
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
class AbheftenController {

    record Abheftung(List<Blatt> dokumente, Originalzustand zustand) {}

    /**
     * @param kategorie Name einer vorhandenen
     * @param person Id, nur bei {@code PERSON}
     * @param jahr fehlt für jedes Jahr
     * @param ersetzen auch wenn das bisher woandershin gehört
     */
    record NeuePapierregel(
            UUID ort,
            String kategorie,
            Regelbesitz besitz,
            @Nullable UUID person,
            @Nullable Integer jahr,
            @Nullable Boolean ersetzen) {}

    private final Abheften abheften;
    private final Papierregeln regeln;

    AbheftenController(Abheften abheften, Papierregeln regeln) {
        this.abheften = abheften;
        this.regeln = regeln;
    }

    /** Ohne Angabe nur die eigenen Dokumente. {@code alle} geht vor {@code besitzer}. */
    @GetMapping("/abheften")
    Abheftliste liste(
            @AuthenticationPrincipal Angemeldet ich,
            @RequestParam(defaultValue = "false") boolean alle,
            @RequestParam(required = false) @Nullable UUID besitzer) {
        return abheften.liste(ich.id(), alle ? null : besitzer == null ? ich.id() : besitzer);
    }

    /** Geht mit denselben Zuständen wie {@code PUT /dokumente/{nummer}/original}. */
    @PostMapping("/abheften")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void hefteAb(@AuthenticationPrincipal Angemeldet ich, @RequestBody Abheftung abheftung) {
        abheften.hefteAb(ich.id(), abheftung.dokumente(), abheftung.zustand());
    }

    @GetMapping("/papierregeln")
    List<Papierregel> regeln() {
        return regeln.alle();
    }

    /** Die Antwort 409 fragt nach, wenn dieselben Dokumente bisher woandershin gehören. */
    @PostMapping("/papierregeln")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void legeAn(@AuthenticationPrincipal Angemeldet ich, @RequestBody NeuePapierregel neu) {
        regeln.legeAn(
                ich.id(),
                new Papierwunsch(neu.ort(), neu.kategorie(), neu.besitz(), neu.person(), neu.jahr()),
                Boolean.TRUE.equals(neu.ersetzen()));
    }

    @PostMapping("/papierregeln/{id}/entfernung")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void entferne(@AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id) {
        regeln.entferne(ich.id(), id);
    }
}
