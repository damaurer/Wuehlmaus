package io.github.damaurer.wuehlmaus.fakten;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Faktangabe;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Fund;
import io.github.damaurer.wuehlmaus.fakten.Umhaengen.Inhaber;
import io.github.damaurer.wuehlmaus.fakten.Umhaengen.Wem;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Was die Wühlmaus aus einem Dokument ausgelesen hat. */
@RestController
@RequestMapping("/dokumente/{nummer}/fakten")
class FaktenController {

    /** @param wert was im Dokument steht, zum Bestätigen unverändert */
    record GepruefterFakt(String wert) {

        /** Ohne den Wert. */
        @Override
        public String toString() {
            return "GepruefterFakt";
        }
    }

    /**
     * @param personen Ids, nur bei {@link Wem#PERSONEN}
     * @param auchGleiche ebenso in den Dokumenten aus {@link GleicheNummer}
     */
    record Inhaberwahl(
            @Nullable Wem wem,
            @Nullable List<UUID> personen,
            @Nullable Boolean auchGleiche) {}

    /**
     * Andere Dokumente, in denen dieselbe Nummer bei denselben Personen steht.
     *
     * @param titel nur die neuesten
     */
    record GleicheNummer(int anzahl, List<String> titel) {}

    private static final int TITEL_HOECHSTENS = 3;

    private final Faktenauskunft auskunft;
    private final Angabenpruefung pruefung;
    private final Umhaengen umhaengen;

    FaktenController(Faktenauskunft auskunft, Angabenpruefung pruefung, Umhaengen umhaengen) {
        this.auskunft = auskunft;
        this.pruefung = pruefung;
        this.umhaengen = umhaengen;
    }

    @GetMapping
    List<Faktangabe> liste(@AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer) {
        return auskunft.zuDokument(ich.id(), nummer);
    }

    @PutMapping("/{id}/pruefung")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void pruefe(
            @AuthenticationPrincipal Angemeldet ich,
            @PathVariable long nummer,
            @PathVariable UUID id,
            @RequestBody GepruefterFakt geprueft) {
        pruefung.pruefe(ich.id(), nummer, id, geprueft.wert());
    }

    @GetMapping("/{id}/gleiche")
    GleicheNummer gleiche(@AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer, @PathVariable UUID id) {
        List<Dokument> dokumente = umhaengen.gleiche(ich.id(), nummer, id).stream()
                .map(Fund::dokument)
                .distinct()
                .toList();
        return new GleicheNummer(
                dokumente.size(),
                dokumente.stream().limit(TITEL_HOECHSTENS).map(Dokument::titel).toList());
    }

    /** Sagt, wem die Nummer gehört. Wer das Dokument sieht, ändert sich dadurch nicht. */
    @PutMapping("/{id}/inhaber")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void haengeUm(
            @AuthenticationPrincipal Angemeldet ich,
            @PathVariable long nummer,
            @PathVariable UUID id,
            @RequestBody Inhaberwahl wahl) {
        if (wahl.wem() == null) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("fakt.fehler.wem"));
        }
        umhaengen.haengeUm(
                ich.id(),
                nummer,
                id,
                new Inhaber(wahl.wem(), wahl.personen() == null ? List.of() : wahl.personen()),
                Boolean.TRUE.equals(wahl.auchGleiche()));
    }
}
