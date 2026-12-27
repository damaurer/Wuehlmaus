package io.github.damaurer.wuehlmaus.personen;

import io.github.damaurer.wuehlmaus.personen.Gruppen.Gruppe;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Gruppen verwalten. Was davon nur der Verwalter darf, prüft {@link Gruppen}. */
@RestController
@RequestMapping("/gruppen")
class GruppenController {

    record NeueGruppe(String name, @Nullable List<UUID> mitglieder) {}

    record GeaenderteGruppe(
            String name,
            @Nullable List<UUID> dazu,
            @Nullable List<UUID> weg) {}

    private final Gruppen gruppen;

    GruppenController(Gruppen gruppen) {
        this.gruppen = gruppen;
    }

    @GetMapping
    List<Gruppe> alle() {
        return gruppen.alle();
    }

    /** Für alle, die festlegen, wer etwas sehen darf. */
    @GetMapping("/namen")
    List<Gruppe> zurWahl() {
        return gruppen.zurWahl();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void legeAn(@AuthenticationPrincipal Angemeldet ich, @RequestBody NeueGruppe gruppe) {
        gruppen.legeAn(ich.id(), gruppe.name(), gruppe.mitglieder());
    }

    @PutMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void aendere(@AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id, @RequestBody GeaenderteGruppe gruppe) {
        gruppen.aendere(ich.id(), id, gruppe.name(), gruppe.dazu(), gruppe.weg());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void loesche(@AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id) {
        gruppen.loesche(ich.id(), id);
    }
}
