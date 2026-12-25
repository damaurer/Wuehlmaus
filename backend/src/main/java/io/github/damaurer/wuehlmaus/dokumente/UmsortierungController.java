package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.dokumente.Umsortierung.Gruppierung;
import io.github.damaurer.wuehlmaus.dokumente.Umsortierung.Ordnergruppen;
import io.github.damaurer.wuehlmaus.dokumente.Umsortierung.Umsortierungslage;
import io.github.damaurer.wuehlmaus.dokumente.Umsortierung.Umzugsdateien;
import io.github.damaurer.wuehlmaus.personen.Angemeldet;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Dass das nur der Verwalter darf, prüft {@link Umsortierung}. */
@RestController
@RequestMapping("/umsortierung")
class UmsortierungController {

    /**
     * @param datei eine einzelne, sonst gilt es für den ganzen {@code ordner}
     * @param nach ob {@code ordner} der neue oder der alte ist
     */
    record Umzugsauswahl(
            @Nullable UUID datei,
            Gruppierung nach,
            @Nullable String ordner,
            boolean ausgenommen) {}

    /** @param dateien so viele, wie die Person vor sich sieht */
    record Umzugsfreigabe(long dateien) {}

    private final Umsortierung umsortierung;

    UmsortierungController(Umsortierung umsortierung) {
        this.umsortierung = umsortierung;
    }

    @GetMapping
    Umsortierungslage lage(@AuthenticationPrincipal Angemeldet ich) {
        return umsortierung.lage(ich.id());
    }

    @GetMapping("/ordner")
    Ordnergruppen ordner(
            @AuthenticationPrincipal Angemeldet ich,
            @RequestParam Gruppierung nach,
            @RequestParam(defaultValue = "0") int seite) {
        return umsortierung.ordner(ich.id(), nach, seite);
    }

    @GetMapping("/dateien")
    Umzugsdateien dateien(
            @AuthenticationPrincipal Angemeldet ich,
            @RequestParam Gruppierung nach,
            @RequestParam String ordner,
            @RequestParam(defaultValue = "0") int seite) {
        return umsortierung.dateien(ich.id(), nach, ordner, seite);
    }

    @GetMapping("/{durchgang}/gebliebene")
    Umzugsdateien gebliebene(
            @AuthenticationPrincipal Angemeldet ich,
            @PathVariable UUID durchgang,
            @RequestParam(defaultValue = "0") int seite) {
        return umsortierung.gebliebene(ich.id(), durchgang, seite);
    }

    /** Beginnt eine neue Vorschau. */
    @PostMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void beginne(@AuthenticationPrincipal Angemeldet ich) {
        umsortierung.beginne(ich.id());
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void verwirf() {
        umsortierung.verwirf();
    }

    @PutMapping("/auswahl")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void waehle(@AuthenticationPrincipal Angemeldet ich, @RequestBody Umzugsauswahl auswahl) {
        umsortierung.waehle(ich.id(), auswahl.datei(), auswahl.nach(), auswahl.ordner(), auswahl.ausgenommen());
    }

    @PostMapping("/{durchgang}/freigabe")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void gibFrei(
            @AuthenticationPrincipal Angemeldet ich,
            @PathVariable UUID durchgang,
            @RequestBody Umzugsfreigabe freigabe) {
        umsortierung.gibFrei(ich.id(), durchgang, freigabe.dateien());
    }

    @PostMapping("/anhalten")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void halteAn() {
        umsortierung.halteAn();
    }

    @PostMapping("/fortsetzen")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void setzeFort() {
        umsortierung.setzeFort();
    }

    @PostMapping("/{durchgang}/ruecknahme")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void nimmZurueck(@PathVariable UUID durchgang) {
        umsortierung.nimmZurueck(durchgang);
    }
}
