package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Verschieben.Besitz;
import io.github.damaurer.wuehlmaus.dokumente.Verschieben.Ziel;
import io.github.damaurer.wuehlmaus.dokumente.Vorschlaege.Anzahl;
import io.github.damaurer.wuehlmaus.dokumente.Vorschlaege.Auswahl;
import io.github.damaurer.wuehlmaus.dokumente.Vorschlaege.Vorschlagsliste;
import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class VorschlaegeController {

    record Vorschlagsbestaetigung(List<Auswahl> dokumente) {}

    /**
     * Was fehlt, bleibt, wie es ist.
     *
     * @param besitzer Id einer Person
     * @param gemeinsam geht vor {@code besitzer}
     * @param kategorie Name einer vorhandenen
     * @param sichtBestaetigt die Person weiß, wer die Dokumente danach zusätzlich sieht
     */
    record Verschiebung(
            List<Auswahl> dokumente,
            @Nullable UUID besitzer,
            @Nullable Boolean gemeinsam,
            @Nullable String kategorie,
            @Nullable Integer jahr,
            @Nullable Boolean sichtBestaetigt) {}

    private final Vorschlaege vorschlaege;
    private final Verschieben verschieben;
    private final Kategorien kategorien;

    VorschlaegeController(Vorschlaege vorschlaege, Verschieben verschieben, Kategorien kategorien) {
        this.vorschlaege = vorschlaege;
        this.verschieben = verschieben;
        this.kategorien = kategorien;
    }

    /** Ohne Angabe nur zu Dokumenten, um die sich die Person kümmert. {@code alle} geht vor {@code besitzer}. */
    @GetMapping("/vorschlaege")
    Vorschlagsliste liste(
            @AuthenticationPrincipal Angemeldet ich,
            @RequestParam(defaultValue = "false") boolean alle,
            @RequestParam(required = false) @Nullable UUID besitzer,
            @RequestParam(required = false) @Nullable UUID ordner,
            @RequestParam(defaultValue = "0") int seite) {
        return vorschlaege.liste(ich.id(), Vorfilter.fuerHinweise(alle, besitzer), ordner, seite);
    }

    /** Zu Dokumenten, um die sich die Person kümmert, für den Zähler im Menü. */
    @GetMapping("/vorschlaege/anzahl")
    Anzahl anzahl(@AuthenticationPrincipal Angemeldet ich) {
        return vorschlaege.anzahl(ich.id(), Vorfilter.FUER_MICH);
    }

    @PostMapping("/vorschlaege/bestaetigung")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void bestaetige(@AuthenticationPrincipal Angemeldet ich, @RequestBody Vorschlagsbestaetigung bestaetigung) {
        vorschlaege.bestaetige(ich.id(), bestaetigung.dokumente());
    }

    /** Alle Dokumente, nicht nur vorgeschlagene. Die Antwort 409 fragt nach, wenn mehr Personen sie sehen könnten. */
    @PostMapping("/dokumente/verschiebung")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void verschiebe(@AuthenticationPrincipal Angemeldet ich, @RequestBody Verschiebung verschiebung) {
        Besitz besitz = Boolean.TRUE.equals(verschiebung.gemeinsam())
                ? new Besitz(null)
                : verschiebung.besitzer() == null ? null : new Besitz(verschiebung.besitzer());
        UUID kategorie = verschiebung.kategorie() == null
                ? null
                : kategorien
                        .finde(verschiebung.kategorie())
                        .orElseThrow(() ->
                                new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("vorschlag.fehler.kategorieUnbekannt")));
        verschieben.verschiebe(
                ich.id(),
                verschiebung.dokumente(),
                new Ziel(besitz, kategorie, verschiebung.jahr()),
                Boolean.TRUE.equals(verschiebung.sichtBestaetigt()));
    }
}
