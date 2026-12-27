package io.github.damaurer.wuehlmaus.personen;

import io.github.damaurer.wuehlmaus.personen.Konten.Konto;
import io.github.damaurer.wuehlmaus.personen.Konten.Mitglied;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Wer zum Haushalt gehört, und Konten verwalten. Dass Letzteres nur der Verwalter darf, prüft {@link Konten}. */
@RestController
@RequestMapping("/personen")
class PersonenController {

    record NeuesKonto(String name, String anmeldename, String passwort, Person.Rolle rolle) {}

    record NeueRolle(Person.Rolle rolle) {}

    record NeuesPasswort(String passwort) {}

    private final Konten konten;

    PersonenController(Konten konten) {
        this.konten = konten;
    }

    @GetMapping
    List<Konto> alle() {
        return konten.alle();
    }

    @GetMapping("/namen")
    List<Mitglied> namen() {
        return konten.mitglieder();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void legeAn(@AuthenticationPrincipal Angemeldet ich, @RequestBody NeuesKonto konto) {
        konten.legeAn(ich.id(), konto.name(), konto.anmeldename(), konto.passwort(), konto.rolle());
    }

    @PutMapping("/{id}/sperre")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void sperre(@AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id) {
        konten.sperre(ich.id(), id);
    }

    @DeleteMapping("/{id}/sperre")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void entsperre(@AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id) {
        konten.entsperre(ich.id(), id);
    }

    @PutMapping("/{id}/rolle")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void setzeRolle(@AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id, @RequestBody NeueRolle neu) {
        konten.setzeRolle(ich.id(), id, neu.rolle());
    }

    @PutMapping("/{id}/passwort")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void setzePasswortZurueck(
            @AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id, @RequestBody NeuesPasswort neu) {
        konten.setzePasswortZurueck(ich.id(), id, neu.passwort());
    }
}
