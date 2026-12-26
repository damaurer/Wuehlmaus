package io.github.damaurer.wuehlmaus.formulare;

import io.github.damaurer.wuehlmaus.formulare.Formularansichten.Formularansicht;
import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import io.github.damaurer.wuehlmaus.texte.Formulardateien.Kopie;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/dokumente/{nummer}/formular")
class FormularController {

    private final Formularansichten formulare;

    FormularController(Formularansichten formulare) {
        this.formulare = formulare;
    }

    /** @param trotzdem mit den eigenen Angaben, auch wenn das Formular andere betrifft */
    @GetMapping
    Formularansicht formular(
            @AuthenticationPrincipal Angemeldet ich,
            @PathVariable long nummer,
            @RequestParam(defaultValue = "false") boolean trotzdem) {
        return formulare.zu(ich.id(), nummer, trotzdem);
    }

    /** Eine gefüllte Kopie zum Speichern. Wie beim Original öffnet sie sich nie im Browser. */
    @GetMapping(path = "/datei", produces = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    ResponseEntity<Resource> datei(
            @AuthenticationPrincipal Angemeldet ich,
            @PathVariable long nummer,
            @RequestParam(defaultValue = "false") boolean trotzdem)
            throws IOException, InterruptedException {
        Kopie kopie = formulare.datei(ich.id(), nummer, trotzdem);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename(kopie.name(), StandardCharsets.UTF_8)
                                .build()
                                .toString())
                .body(new ByteArrayResource(kopie.inhalt()));
    }
}
