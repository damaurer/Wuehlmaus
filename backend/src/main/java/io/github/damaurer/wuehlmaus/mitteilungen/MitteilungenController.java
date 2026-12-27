package io.github.damaurer.wuehlmaus.mitteilungen;

import io.github.damaurer.wuehlmaus.mitteilungen.Mitteilungen.Mitteilungsliste;
import io.github.damaurer.wuehlmaus.mitteilungen.Mitteilungen.Mitteilungsstand;
import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Immer nur das eigene Vorhaben. Verschickt wird hier nichts, das geht nur einzeln über die Schreiben. */
@RestController
class MitteilungenController {

    /** @param gueltigAb muss dastehen, eines der beiden anderen auch */
    record Wechseleingabe(
            @Nullable String anschrift,
            @Nullable String iban,
            @Nullable LocalDate gueltigAb) {}

    /** @param empfaenger sein Schlüssel */
    record Standeingabe(String empfaenger, Mitteilungsstand stand) {}

    private final Mitteilungen mitteilungen;
    private final Angabenwechsel wechsel;
    private final Mitteilungsstaende staende;

    MitteilungenController(Mitteilungen mitteilungen, Angabenwechsel wechsel, Mitteilungsstaende staende) {
        this.mitteilungen = mitteilungen;
        this.wechsel = wechsel;
        this.staende = staende;
    }

    @GetMapping("/mitteilungen")
    Mitteilungsliste zeige(@AuthenticationPrincipal Angemeldet ich) {
        return mitteilungen.zeige(ich.id());
    }

    /** Ändern sich die Werte, gilt wieder als offen, wer schon Bescheid wusste. */
    @PutMapping("/mitteilungen")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void setze(@AuthenticationPrincipal Angemeldet ich, @RequestBody Wechseleingabe eingabe) {
        wechsel.setze(ich.id(), eingabe.anschrift(), eingabe.iban(), eingabe.gueltigAb());
    }

    /** Die Liste ist erledigt. */
    @DeleteMapping("/mitteilungen")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void beende(@AuthenticationPrincipal Angemeldet ich) {
        wechsel.beende(ich.id());
    }

    @PutMapping("/mitteilungen/stand")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void setzeStand(@AuthenticationPrincipal Angemeldet ich, @RequestBody Standeingabe eingabe) {
        staende.setze(ich.id(), eingabe.empfaenger(), eingabe.stand());
    }

    /** Übernimmt die neuen Werte ab dem Stichtag in „Meine Angaben“. */
    @PostMapping("/mitteilungen/angaben")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void uebernimm(@AuthenticationPrincipal Angemeldet ich) {
        mitteilungen.uebernimm(ich.id());
    }
}
