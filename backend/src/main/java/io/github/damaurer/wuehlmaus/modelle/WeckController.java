package io.github.damaurer.wuehlmaus.modelle;

import io.github.damaurer.wuehlmaus.modelle.Weckeinstellungen.Weckangaben;
import io.github.damaurer.wuehlmaus.modelle.Weckeinstellungen.Weckuebersicht;
import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Einstellen, wie der PC mit dem LLM geweckt wird. Dass das nur der Verwalter darf, prüft {@link Weckeinstellungen}. */
@RestController
@RequestMapping("/llm/wecken")
class WeckController {

    /** @param schluessel kommt in das Programm für den PC */
    record Programmzugang(String schluessel) {}

    private final Weckeinstellungen einstellungen;

    WeckController(Weckeinstellungen einstellungen) {
        this.einstellungen = einstellungen;
    }

    @GetMapping
    Weckuebersicht uebersicht() {
        return einstellungen.uebersicht();
    }

    @PutMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void speichere(@AuthenticationPrincipal Angemeldet ich, @RequestBody Weckangaben angaben) {
        einstellungen.speichere(ich.id(), angaben);
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void entferne(@AuthenticationPrincipal Angemeldet ich) {
        einstellungen.entferne(ich.id());
    }

    @PostMapping("/test")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void teste() {
        einstellungen.teste();
    }

    @PostMapping("/programm")
    Programmzugang gibProgrammAus(@AuthenticationPrincipal Angemeldet ich) {
        return new Programmzugang(einstellungen.gibProgrammAus(ich.id()));
    }
}
