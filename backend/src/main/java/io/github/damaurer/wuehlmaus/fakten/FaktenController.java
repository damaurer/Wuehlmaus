package io.github.damaurer.wuehlmaus.fakten;

import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Faktangabe;
import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import java.util.List;
import java.util.UUID;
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

    private final Faktenauskunft auskunft;
    private final Angabenpruefung pruefung;

    FaktenController(Faktenauskunft auskunft, Angabenpruefung pruefung) {
        this.auskunft = auskunft;
        this.pruefung = pruefung;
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
}
