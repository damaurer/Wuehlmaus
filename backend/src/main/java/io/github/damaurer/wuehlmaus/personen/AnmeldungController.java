package io.github.damaurer.wuehlmaus.personen;

import io.github.damaurer.wuehlmaus.personen.Konten.EigenesKonto;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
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

@RestController
class AnmeldungController {

    /**
     * Ohne Person ist niemand angemeldet.
     *
     * @param eingerichtet ob es schon ein Konto gibt
     * @param einrichtungLaeuft ob die Person zuerst die Einrichtung sieht
     */
    record Anmeldestand(boolean eingerichtet, @Nullable EigenesKonto person, boolean einrichtungLaeuft) {}

    record Anmeldedaten(String anmeldename, String passwort) {}

    /** @param code vom Gerät, siehe {@link Einrichtungsbefehl} */
    record ErstesKonto(String code, String name, String anmeldename, String passwort) {}

    record Passwortwechsel(String bisher, String neu) {}

    record Sprachwahl(String sprache) {}

    private final Konten konten;

    AnmeldungController(Konten konten) {
        this.konten = konten;
    }

    @GetMapping("/anmeldung")
    Anmeldestand stand(@AuthenticationPrincipal @Nullable Angemeldet ich) {
        if (ich == null) {
            return new Anmeldestand(konten.eingerichtet(), null, false);
        }
        EigenesKonto konto = konten.eigenes(ich.id());
        return new Anmeldestand(true, konto, konten.einrichtungLaeuft(konto));
    }

    @PostMapping("/anmeldung")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void meldeAn(@RequestBody Anmeldedaten daten, HttpServletRequest anfrage, HttpServletResponse antwort) {
        String sitzung = konten.meldeAn(daten.anmeldename(), daten.passwort());
        Sitzungscookie.lies(anfrage).ifPresent(konten::meldeAb);
        Sitzungscookie.setze(anfrage, antwort, sitzung);
    }

    @DeleteMapping("/anmeldung")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void meldeAb(HttpServletRequest anfrage, HttpServletResponse antwort) {
        Sitzungscookie.lies(anfrage).ifPresent(konten::meldeAb);
        Sitzungscookie.entferne(anfrage, antwort);
    }

    @PostMapping("/anmeldung/ersteinrichtung")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void richteEin(@RequestBody ErstesKonto konto, HttpServletRequest anfrage, HttpServletResponse antwort) {
        konten.richteEin(konto.code(), konto.name(), konto.anmeldename(), konto.passwort());
        Sitzungscookie.setze(anfrage, antwort, konten.meldeAn(konto.anmeldename(), konto.passwort()));
    }

    @PutMapping("/ich/passwort")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void aenderePasswort(
            @AuthenticationPrincipal Angemeldet ich,
            @RequestBody Passwortwechsel wechsel,
            HttpServletRequest anfrage,
            HttpServletResponse antwort) {
        Sitzungscookie.setze(anfrage, antwort, konten.aenderePasswort(ich.id(), wechsel.bisher(), wechsel.neu()));
    }

    @PutMapping("/ich/sprache")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void setzeSprache(@AuthenticationPrincipal Angemeldet ich, @RequestBody Sprachwahl wahl) {
        konten.setzeSprache(ich.id(), wahl.sprache());
    }
}
