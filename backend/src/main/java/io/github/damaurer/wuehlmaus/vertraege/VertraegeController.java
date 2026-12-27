package io.github.damaurer.wuehlmaus.vertraege;

import io.github.damaurer.wuehlmaus.dokumente.Verschieben.Besitz;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import io.github.damaurer.wuehlmaus.vertraege.Quelldokument.Zuordnung;
import io.github.damaurer.wuehlmaus.vertraege.Vertraege.Vertragseinzelheiten;
import io.github.damaurer.wuehlmaus.vertraege.Vertraege.Vertragsliste;
import io.github.damaurer.wuehlmaus.vertraege.Vertragspflege.Zugehoerigkeit;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class VertraegeController {

    /**
     * @param besitzer fehlt für die Person selbst
     * @param gemeinsam geht vor {@code besitzer}
     */
    record NeuerVertrag(
            Handangaben angaben,
            @Nullable UUID besitzer,
            @Nullable Boolean gemeinsam) {}

    record AngelegterVertrag(long nummer) {}

    record Fristwunsch(boolean alsFrist) {}

    /** @param vertrag Nummer eines Dokuments, das zum gewünschten Vertrag gehört. Nur bei {@code MIT} */
    record Vertragszuordnung(Zuordnung zuordnung, @Nullable Long vertrag) {}

    private final Vertraege vertraege;
    private final Vertragspflege pflege;

    VertraegeController(Vertraege vertraege, Vertragspflege pflege) {
        this.vertraege = vertraege;
        this.pflege = pflege;
    }

    /** Ohne Angabe nur eigene. {@code alle} geht vor {@code verantwortlich} und das vor {@code besitzer}. */
    @GetMapping("/vertraege")
    Vertragsliste liste(
            @AuthenticationPrincipal Angemeldet ich,
            @RequestParam(defaultValue = "false") boolean alle,
            @RequestParam(defaultValue = "false") boolean verantwortlich,
            @RequestParam(required = false) @Nullable UUID besitzer) {
        return vertraege.liste(ich.id(), Vorfilter.von(ich.id(), alle, verantwortlich, besitzer));
    }

    /** Für einen Vertrag, zu dem es kein Dokument gibt. */
    @PostMapping("/vertraege")
    AngelegterVertrag legeAn(@AuthenticationPrincipal Angemeldet ich, @RequestBody NeuerVertrag vertrag) {
        UUID besitzer = Boolean.TRUE.equals(vertrag.gemeinsam())
                ? null
                : vertrag.besitzer() == null ? ich.id() : vertrag.besitzer();
        return new AngelegterVertrag(pflege.legeAn(ich.id(), vertrag.angaben(), new Besitz(besitzer)));
    }

    /** Die Nummer ist die eines Dokuments, das zum Vertrag gehört. */
    @GetMapping("/vertraege/{nummer}")
    Vertragseinzelheiten einzelheiten(@AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer) {
        return vertraege.einzelheiten(ich.id(), nummer);
    }

    @PutMapping("/vertraege/{nummer}/angaben")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void setzeAngaben(
            @AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer, @RequestBody Handangaben angaben) {
        pflege.setzeAngaben(ich.id(), nummer, angaben);
    }

    /** Ob der Kündigungstag unter den Fristen steht. */
    @PutMapping("/vertraege/{nummer}/frist")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void setzeFrist(
            @AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer, @RequestBody Fristwunsch wunsch) {
        pflege.setzeFrist(ich.id(), nummer, wunsch.alsFrist());
    }

    @GetMapping("/dokumente/{nummer}/vertrag")
    Zugehoerigkeit zugehoerigkeit(@AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer) {
        return pflege.zugehoerigkeit(ich.id(), nummer);
    }

    @PutMapping("/dokumente/{nummer}/vertrag")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void ordneZu(
            @AuthenticationPrincipal Angemeldet ich,
            @PathVariable long nummer,
            @RequestBody Vertragszuordnung zuordnung) {
        pflege.ordneZu(ich.id(), nummer, zuordnung.zuordnung(), zuordnung.vertrag());
    }
}
