package io.github.damaurer.wuehlmaus.texte;

import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import io.github.damaurer.wuehlmaus.texte.Seitenansicht.Inhalt;
import io.github.damaurer.wuehlmaus.texte.Seitenansicht.Seiteninhalt;
import java.io.IOException;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Was in einem Dokument steht und wie es aussieht. */
@RestController
@RequestMapping("/dokumente/{nummer}")
class SeitenansichtController {

    private final Seitenansicht ansicht;

    SeitenansichtController(Seitenansicht ansicht) {
        this.ansicht = ansicht;
    }

    @GetMapping("/inhalt")
    Inhalt inhalt(@AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer) {
        return ansicht.inhalt(ich.id(), nummer);
    }

    @GetMapping(path = "/vorschau", produces = MediaType.IMAGE_JPEG_VALUE)
    byte[] vorschau(@AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer) {
        return ansicht.vorschau(ich.id(), nummer);
    }

    @GetMapping("/seiten/{nr}")
    Seiteninhalt seite(@AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer, @PathVariable int nr) {
        return ansicht.seite(ich.id(), nummer, nr);
    }

    @GetMapping(path = "/seiten/{nr}/bild", produces = MediaType.IMAGE_JPEG_VALUE)
    byte[] bild(@AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer, @PathVariable int nr)
            throws IOException, InterruptedException {
        return ansicht.bild(ich.id(), nummer, nr);
    }
}
