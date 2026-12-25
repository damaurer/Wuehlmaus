package io.github.damaurer.wuehlmaus.einlesen;

import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Quellenart;
import io.github.damaurer.wuehlmaus.einlesen.Quellen.Besitz;
import io.github.damaurer.wuehlmaus.einlesen.Quellen.Ordnerwahl;
import io.github.damaurer.wuehlmaus.einlesen.Quellen.Quelle;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Woher Dokumente kommen. Was davon nur der Verwalter darf, prüft {@link Quellen}. */
@RestController
@RequestMapping("/quellen")
class QuellenController {

    /** @param pfad nur, wenn die Dateien dort bleiben, wo sie sind */
    record NeueQuelle(
            Quellenart art,
            String name,
            @Nullable String pfad,
            Besitz besitz,
            @Nullable UUID person) {}

    record GeaenderteQuelle(
            String name, Besitz besitz, @Nullable UUID person) {}

    record Schalterstellung(boolean aktiv) {}

    private final Quellen quellen;

    QuellenController(Quellen quellen) {
        this.quellen = quellen;
    }

    @GetMapping
    List<Quelle> alle(@AuthenticationPrincipal Angemeldet ich) {
        return quellen.alle(ich.id());
    }

    /** Die Ordner zum Auswählen, die unmittelbar in diesem liegen. */
    @GetMapping("/ordner")
    Ordnerwahl ordner(@RequestParam(defaultValue = "") String pfad) {
        return quellen.ordner(pfad);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void legeAn(@AuthenticationPrincipal Angemeldet ich, @RequestBody NeueQuelle neu) {
        quellen.legeAn(ich.id(), neu.art(), neu.name(), neu.pfad(), neu.besitz(), neu.person());
    }

    @PutMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void aendere(@AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id, @RequestBody GeaenderteQuelle neu) {
        quellen.aendere(ich.id(), id, neu.name(), neu.besitz(), neu.person());
    }

    @PutMapping("/{id}/aktiv")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void schalte(
            @AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id, @RequestBody Schalterstellung stellung) {
        quellen.schalte(ich.id(), id, stellung.aktiv());
    }
}
