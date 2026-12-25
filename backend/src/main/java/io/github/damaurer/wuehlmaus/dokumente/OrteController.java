package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.dokumente.Orte.Ort;
import io.github.damaurer.wuehlmaus.dokumente.Orte.Ortsart;
import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/orte")
class OrteController {

    /** @param elternId fehlt für die oberste Ebene */
    record NeuerOrt(@Nullable UUID elternId, String name, Ortsart art) {}

    record GeaenderterOrt(String name, Ortsart art) {}

    /** @param bestaetigt auch wenn dort noch Dokumente liegen */
    record Entfernung(@Nullable Boolean bestaetigt) {}

    private final Orte orte;

    OrteController(Orte orte) {
        this.orte = orte;
    }

    @GetMapping
    List<Ort> alle() {
        return orte.alle();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void legeAn(@AuthenticationPrincipal Angemeldet ich, @RequestBody NeuerOrt ort) {
        orte.legeAn(ich.id(), ort.elternId(), ort.name(), ort.art());
    }

    @PutMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void aendere(@AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id, @RequestBody GeaenderterOrt ort) {
        orte.aendere(ich.id(), id, ort.name(), ort.art());
    }

    /** Die Antwort 409 fragt nach, wenn dort noch Dokumente liegen, die die Person sieht. */
    @PostMapping("/{id}/entfernung")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void entferne(@AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id, @RequestBody Entfernung entfernung) {
        orte.entferne(ich.id(), id, Boolean.TRUE.equals(entfernung.bestaetigt()));
    }
}
