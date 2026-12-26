package io.github.damaurer.wuehlmaus.formulare;

import io.github.damaurer.wuehlmaus.formulare.Unterschriften.Unterschriftsstand;
import io.github.damaurer.wuehlmaus.formulare.Unterschriften.Verwendung;
import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Immer nur die eigene Unterschrift. Für die anderer Personen gibt es keine Adresse, auch nicht für den Verwalter. */
@RestController
class UnterschriftController {

    /** @param verwendungen die letzten zuerst */
    record MeineUnterschrift(Unterschriftsstand stand, List<Verwendung> verwendungen) {}

    /** @param bild ein PNG mit durchsichtigem Grund, in Base64 */
    record NeueUnterschrift(byte[] bild) {}

    private final Unterschriften unterschriften;

    UnterschriftController(Unterschriften unterschriften) {
        this.unterschriften = unterschriften;
    }

    @GetMapping("/unterschrift")
    MeineUnterschrift lies(@AuthenticationPrincipal Angemeldet ich) {
        return new MeineUnterschrift(unterschriften.stand(ich.id()), unterschriften.verwendungen(ich.id()));
    }

    @GetMapping(path = "/unterschrift/bild", produces = MediaType.IMAGE_PNG_VALUE)
    ResponseEntity<byte[]> bild(@AuthenticationPrincipal Angemeldet ich) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(unterschriften.bild(ich.id()));
    }

    /** Ersetzt die bisherige. */
    @PutMapping("/unterschrift")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void hinterlege(@AuthenticationPrincipal Angemeldet ich, @RequestBody NeueUnterschrift neu) {
        unterschriften.hinterlege(ich.id(), neu.bild());
    }

    @DeleteMapping("/unterschrift")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void loesche(@AuthenticationPrincipal Angemeldet ich) {
        unterschriften.loesche(ich.id());
    }
}
