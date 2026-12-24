package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Regeln.Besitzer;
import io.github.damaurer.wuehlmaus.dokumente.Regeln.Einordnungsregel;
import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class RegelnController {

    /**
     * @param kategorie Name einer vorhandenen, für Regeln zur Kategorie
     * @param besitzer Id einer Person, für Regeln zum Besitzer
     * @param gemeinsam geht vor {@code besitzer}
     * @param alleArten soll für alle Dokumente des Absenders gelten, nicht nur für diese Art
     */
    record Regelaenderung(
            @Nullable String kategorie,
            @Nullable UUID besitzer,
            @Nullable Boolean gemeinsam,
            @Nullable Boolean alleArten) {}

    record Regelschalter(boolean aktiv) {}

    private final Regeln regeln;
    private final Kategorien kategorien;

    RegelnController(Regeln regeln, Kategorien kategorien) {
        this.regeln = regeln;
        this.kategorien = kategorien;
    }

    @GetMapping("/regeln")
    List<Einordnungsregel> alle() {
        return regeln.alle();
    }

    @PutMapping("/regeln/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void aendere(
            @AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id, @RequestBody Regelaenderung aenderung) {
        UUID kategorie = aenderung.kategorie() == null
                ? null
                : kategorien
                        .finde(aenderung.kategorie())
                        .orElseThrow(() ->
                                new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("vorschlag.fehler.kategorieUnbekannt")));
        Besitzer besitzer = Boolean.TRUE.equals(aenderung.gemeinsam())
                ? new Besitzer(null)
                : aenderung.besitzer() == null ? null : new Besitzer(aenderung.besitzer());
        regeln.aendere(ich.id(), id, kategorie, besitzer, Boolean.TRUE.equals(aenderung.alleArten()));
    }

    @PutMapping("/regeln/{id}/aktiv")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void schalte(@AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id, @RequestBody Regelschalter schalter) {
        regeln.schalte(ich.id(), id, schalter.aktiv());
    }
}
