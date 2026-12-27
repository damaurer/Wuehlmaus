package io.github.damaurer.wuehlmaus.personen;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.personen.Anbieter.Gestoert;
import io.github.damaurer.wuehlmaus.personen.Anbieteranmeldung.Antwort;
import io.github.damaurer.wuehlmaus.personen.Anbieteranmeldung.Beginn;
import io.github.damaurer.wuehlmaus.personen.Anbieteranmeldung.Ergebnis;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Conditional;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Anmelden über den fremden Anmeldedienst. Ohne vollständige Angaben beim Start gibt es diese Adressen nicht.
 *
 * <p>{@link #beginne} und {@link #beende} öffnet der Browser als Seite, deshalb leiten sie immer weiter.
 */
@RestController
@Conditional(Anbietereinstellung.Vollstaendig.class)
class AnbieterController {

    static final String BEGINN = "/anmeldung/anbieter";
    static final String ANTWORT = BEGINN + "/antwort";

    record Verknuepfungswunsch(String passwort) {}

    /** @param adresse beim Anmeldedienst, dorthin geht der Browser als Nächstes */
    record Weiterleitung(URI adresse) {}

    private final Anbieteranmeldung anmeldung;
    private final Anbietereinstellung einstellung;

    AnbieterController(Anbieteranmeldung anmeldung, Anbieter anbieter) {
        this.anmeldung = anmeldung;
        einstellung = anbieter.einstellung().orElseThrow();
    }

    /**
     * @param umgeleitet steht da, wenn der Browser schon einmal auf die eigene Adresse umgeleitet wurde
     * @param erneut nach dem Passwort fragen, auch wenn der Dienst die Person noch kennt
     */
    @GetMapping(BEGINN)
    ResponseEntity<Void> beginne(
            @RequestParam(required = false) @Nullable String ziel,
            @RequestParam(defaultValue = "false") boolean umgeleitet,
            @RequestParam(defaultValue = "false") boolean erneut,
            HttpServletRequest anfrage,
            HttpServletResponse antwort) {
        boolean fragen = erneut || Anbietercookie.ABGEMELDET.lies(anfrage).isPresent();
        // Unter einer anderen Adresse gesetzt, käme das Cookie beim Rücksprung nicht mit.
        if (!umgeleitet && !einstellung.istEigene(anfrage.getHeader(HttpHeaders.HOST))) {
            return weiter(einstellung.eigeneAdresse()
                    + "/api" + BEGINN + "?umgeleitet=true&erneut=" + fragen
                    + (ziel == null ? "" : "&ziel=" + URLEncoder.encode(ziel, StandardCharsets.UTF_8)));
        }
        try {
            Beginn beginn = anmeldung.beginneAnmeldung(
                    Anbietercookie.VORGANG.lies(anfrage).orElse(null), ziel, fragen);
            Anbietercookie.VORGANG.setze(anfrage, antwort, beginn.browser());
            return weiter(beginn.adresse().toString());
        } catch (Gestoert e) {
            return weiter(anmeldung.gestoert(ziel));
        }
    }

    /** Hierhin schickt der Anmeldedienst den Browser zurück. */
    @GetMapping(ANTWORT)
    ResponseEntity<Void> beende(
            @RequestParam(required = false) @Nullable String state,
            @RequestParam(required = false) @Nullable String code,
            @RequestParam(required = false) @Nullable String error,
            @RequestParam(required = false) @Nullable String iss,
            HttpServletRequest anfrage,
            HttpServletResponse antwort) {
        Ergebnis ergebnis = anmeldung.beende(
                new Antwort(state, code, error, iss),
                Anbietercookie.VORGANG.lies(anfrage).orElse(null));
        if (ergebnis.sitzung() != null) {
            Sitzungscookie.lies(anfrage).ifPresent(anmeldung::meldeAb);
            Sitzungscookie.setze(anfrage, antwort, ergebnis.sitzung());
            Anbietercookie.ABGEMELDET.entferne(anfrage, antwort);
        }
        return weiter(ergebnis.ziel());
    }

    @PostMapping("/ich/anbieter")
    Weiterleitung verknuepfe(
            @AuthenticationPrincipal Angemeldet ich,
            @RequestBody Verknuepfungswunsch wunsch,
            HttpServletRequest anfrage,
            HttpServletResponse antwort) {
        if (!einstellung.istEigene(anfrage.getHeader(HttpHeaders.HOST))) {
            throw new Abgelehnt(
                    HttpStatus.CONFLICT,
                    Text.von(
                            "anbieter.fehler.andereAdresse",
                            "adresse",
                            einstellung.eigeneAdresse().toString()));
        }
        try {
            Beginn beginn = anmeldung.beginneVerknuepfung(
                    ich.id(), Sitzungscookie.lies(anfrage).orElse(""), wunsch.passwort());
            Anbietercookie.VORGANG.setze(anfrage, antwort, beginn.browser());
            return new Weiterleitung(beginn.adresse());
        } catch (Gestoert e) {
            throw new Abgelehnt(HttpStatus.SERVICE_UNAVAILABLE, Text.von("anbieter.fehler.gestoert"));
        }
    }

    @DeleteMapping("/ich/anbieter")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void trenne(@AuthenticationPrincipal Angemeldet ich) {
        anmeldung.trenne(ich.id());
    }

    private static ResponseEntity<Void> weiter(String adresse) {
        return ResponseEntity.status(HttpStatus.FOUND)
                .header(HttpHeaders.LOCATION, adresse)
                .build();
    }
}
