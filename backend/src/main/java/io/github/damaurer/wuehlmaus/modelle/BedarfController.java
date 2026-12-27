package io.github.damaurer.wuehlmaus.modelle;

import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** Fragt das Programm auf dem LLM-PC alle paar Sekunden ab. Es hat kein Konto, nur einen Schlüssel. */
@RestController
class BedarfController {

    static final String SCHLUESSEL = "X-Wuehlmaus-Schluessel";

    /** @param gebraucht der PC soll wach bleiben */
    record Bedarf(boolean gebraucht) {}

    private final Wachhalten wachhalten;

    BedarfController(Wachhalten wachhalten) {
        this.wachhalten = wachhalten;
    }

    @GetMapping("/llm/bedarf")
    Bedarf bedarf(@RequestHeader(name = SCHLUESSEL, required = false) @Nullable String schluessel) {
        return new Bedarf(wachhalten.gebraucht(schluessel));
    }
}
