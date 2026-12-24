package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.dokumente.Beschraenkungen.Ordnerzeile;
import io.github.damaurer.wuehlmaus.dokumente.Beschraenkungen.Sichtbarkeit;
import io.github.damaurer.wuehlmaus.dokumente.Beschraenkungen.Sichtregel;
import io.github.damaurer.wuehlmaus.dokumente.Beschraenkungen.Sichtvorschau;
import io.github.damaurer.wuehlmaus.dokumente.Beschraenkungen.Sichtziel;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Wer Dokumente und Ordner sieht. */
@RestController
class BeschraenkungenController {

    /**
     * @param vorher was die Person gerade eingestellt sieht
     * @param sichtBestaetigt sie weiß, wer es danach zusätzlich sieht. Zählt nicht bei der Vorschau
     */
    record Beschraenkungswunsch(
            Sichtregel vorher, Sichtregel nachher, @Nullable Boolean sichtBestaetigt) {}

    private final Beschraenkungen beschraenkungen;
    private final Dokumente dokumente;

    BeschraenkungenController(Beschraenkungen beschraenkungen, Dokumente dokumente) {
        this.beschraenkungen = beschraenkungen;
        this.dokumente = dokumente;
    }

    @GetMapping("/dokumente/{nummer}/beschraenkung")
    Sichtbarkeit sichtbarkeit(@AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer) {
        return beschraenkungen.sichtbarkeit(
                ich.id(), dokumente.finde(ich.id(), nummer).id());
    }

    /** Was die Änderung bewirken würde. Ändert nichts. */
    @PostMapping("/dokumente/{nummer}/beschraenkung/vorschau")
    Sichtvorschau zeigeVorschau(
            @AuthenticationPrincipal Angemeldet ich,
            @PathVariable long nummer,
            @RequestBody Beschraenkungswunsch wunsch) {
        return beschraenkungen.vorschau(ich.id(), dokument(ich, nummer), wunsch.vorher(), wunsch.nachher());
    }

    /** Die Antwort 409 fragt nach, wenn danach mehr Personen das Dokument sehen. */
    @PutMapping("/dokumente/{nummer}/beschraenkung")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void beschraenke(
            @AuthenticationPrincipal Angemeldet ich,
            @PathVariable long nummer,
            @RequestBody Beschraenkungswunsch wunsch) {
        aendere(ich, dokument(ich, nummer), wunsch);
    }

    /** Nur Ordner, von denen die Person wissen darf. */
    @GetMapping("/ordner")
    List<Ordnerzeile> ordner(@AuthenticationPrincipal Angemeldet ich) {
        return beschraenkungen.ordner(ich.id());
    }

    /** Was die Änderung bewirken würde. Ändert nichts. */
    @PostMapping("/ordner/{id}/beschraenkung/vorschau")
    Sichtvorschau zeigeVorschauZumOrdner(
            @AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id, @RequestBody Beschraenkungswunsch wunsch) {
        return beschraenkungen.vorschau(ich.id(), Sichtziel.ordner(id), wunsch.vorher(), wunsch.nachher());
    }

    /** Die Antwort 409 fragt nach, wenn danach mehr Personen sehen, was darin liegt. */
    @PutMapping("/ordner/{id}/beschraenkung")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void beschraenkeOrdner(
            @AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id, @RequestBody Beschraenkungswunsch wunsch) {
        aendere(ich, Sichtziel.ordner(id), wunsch);
    }

    private void aendere(Angemeldet ich, Sichtziel ziel, Beschraenkungswunsch wunsch) {
        beschraenkungen.aendere(
                ich.id(), ziel, wunsch.vorher(), wunsch.nachher(), Boolean.TRUE.equals(wunsch.sichtBestaetigt()));
    }

    private Sichtziel dokument(Angemeldet ich, long nummer) {
        return Sichtziel.dokument(dokumente.finde(ich.id(), nummer).id());
    }
}
