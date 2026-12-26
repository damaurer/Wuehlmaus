package io.github.damaurer.wuehlmaus.formulare;

import io.github.damaurer.wuehlmaus.formulare.Formularversand.Versandvorschlag;
import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import io.github.damaurer.wuehlmaus.versand.Fassungsversand.Anschreiben;
import java.io.IOException;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Von hier geht nichts hinaus. Das kann nur die Bestätigung der Karte. */
@RestController
class FormularversandController {

    /** @param id der Karte zum Prüfen und Bestätigen */
    record Formularemail(UUID id) {}

    private final Formularversand versand;

    FormularversandController(Formularversand versand) {
        this.versand = versand;
    }

    /** Vorschläge für Empfänger, Betreff und Text. */
    @GetMapping("/dokumente/{nummer}/formular/versand")
    Versandvorschlag vorschlag(@AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer) {
        return versand.vorschlag(ich.id(), nummer);
    }

    /** @param trotzdem mit den eigenen Angaben, auch wenn das Formular andere betrifft */
    @PostMapping("/dokumente/{nummer}/formular/versand")
    Formularemail bereiteVor(
            @AuthenticationPrincipal Angemeldet ich,
            @PathVariable long nummer,
            @RequestParam(defaultValue = "false") boolean trotzdem,
            @RequestBody Anschreiben anschreiben)
            throws IOException, InterruptedException {
        return new Formularemail(versand.bereiteVor(ich.id(), nummer, trotzdem, anschreiben));
    }
}
