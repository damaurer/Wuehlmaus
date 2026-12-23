package io.github.damaurer.wuehlmaus.modelle;

import io.github.damaurer.wuehlmaus.modelle.LlmEinstellungen.Uebersicht;
import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import org.jspecify.annotations.Nullable;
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

/** Das LLM einstellen und testen. Dass das nur der Verwalter darf, prüft {@link LlmEinstellungen}. */
@RestController
@RequestMapping("/llm")
class LlmController {

    record NeuesLlm(String adresse, String modell, @Nullable String schluessel, boolean ausserhalbBestaetigt) {

        /** Ohne den Schlüssel. */
        @Override
        public String toString() {
            return "NeuesLlm";
        }
    }

    private final LlmEinstellungen einstellungen;

    LlmController(LlmEinstellungen einstellungen) {
        this.einstellungen = einstellungen;
    }

    @GetMapping
    Uebersicht uebersicht() {
        return einstellungen.uebersicht();
    }

    @PutMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void speichere(@AuthenticationPrincipal Angemeldet ich, @RequestBody NeuesLlm llm) {
        einstellungen.speichere(ich.id(), llm.adresse(), llm.modell(), llm.schluessel(), llm.ausserhalbBestaetigt());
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
}
