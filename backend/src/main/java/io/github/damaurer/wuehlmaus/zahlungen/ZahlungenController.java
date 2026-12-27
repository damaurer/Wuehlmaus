package io.github.damaurer.wuehlmaus.zahlungen;

import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import java.math.BigDecimal;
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
class ZahlungenController {

    /**
     * @param betrag in Euro
     * @param neuesKonto die Person hat den Hinweis auf das andere Konto gesehen und nachgefragt
     */
    record VerglicheneZahlung(
            @Nullable String empfaenger,
            @Nullable String iban,
            @Nullable BigDecimal betrag,
            @Nullable String zweck,
            @Nullable Boolean neuesKonto) {}

    private final Zahlungen zahlungen;

    ZahlungenController(Zahlungen zahlungen) {
        this.zahlungen = zahlungen;
    }

    @GetMapping("/dokumente/{nummer}/zahlung")
    Zahlung zahlung(@AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer) {
        return zahlungen.zu(ich.id(), nummer);
    }

    @PutMapping("/dokumente/{nummer}/zahlung")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void bestaetige(
            @AuthenticationPrincipal Angemeldet ich,
            @PathVariable long nummer,
            @RequestBody VerglicheneZahlung zahlung) {
        zahlungen.bestaetige(
                ich.id(),
                nummer,
                zahlung.empfaenger(),
                zahlung.iban(),
                zahlung.betrag(),
                zahlung.zweck(),
                Boolean.TRUE.equals(zahlung.neuesKonto()));
    }
}
