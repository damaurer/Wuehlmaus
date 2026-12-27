package io.github.damaurer.wuehlmaus.schreiben;

import io.github.damaurer.wuehlmaus.dokumente.Schreibenart;
import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import io.github.damaurer.wuehlmaus.schreiben.Schreibenansichten.Datei;
import io.github.damaurer.wuehlmaus.schreiben.Schreibenansichten.Schreibenansicht;
import io.github.damaurer.wuehlmaus.schreiben.Schreibenansichten.Schreibenauswahl;
import io.github.damaurer.wuehlmaus.schreiben.Schreibenbearbeitung.Schreibenversand;
import io.github.damaurer.wuehlmaus.versand.Fassungsversand.Anschreiben;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Von hier geht nichts hinaus. Das kann nur die Bestätigung der Karte. */
@RestController
class SchreibenController {

    /** @param wert leer, damit dort nichts steht. Fehlt, damit wieder gilt, was die App einsetzt */
    record Briefeintrag(@Nullable String wert) {}

    /** @param id der Karte zum Prüfen und Bestätigen */
    record Schreibenemail(UUID id) {}

    private final Schreibenansichten ansichten;
    private final Schreibenbearbeitung bearbeitung;

    SchreibenController(Schreibenansichten ansichten, Schreibenbearbeitung bearbeitung) {
        this.ansichten = ansichten;
        this.bearbeitung = bearbeitung;
    }

    /** Was sich zu einem Dokument schreiben lässt, und was schon dabei liegt. */
    @GetMapping("/dokumente/{nummer}/schreiben")
    Schreibenauswahl auswahl(@AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer) {
        return ansichten.auswahl(ich.id(), nummer);
    }

    /** Der Entwurf mit den aktuellen Angaben. Bei einer Kündigung genügt irgendein Dokument des Vertrags. */
    @GetMapping("/dokumente/{nummer}/schreiben/{art}")
    Schreibenansicht schreiben(
            @AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer, @PathVariable Schreibenart art) {
        return ansichten.zu(ich.id(), nummer, art);
    }

    @PutMapping("/dokumente/{nummer}/schreiben/{art}/felder/{feld}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void aendere(
            @AuthenticationPrincipal Angemeldet ich,
            @PathVariable long nummer,
            @PathVariable Schreibenart art,
            @PathVariable Brieffeld feld,
            @RequestBody Briefeintrag eintrag) {
        bearbeitung.aendere(ich.id(), nummer, art, feld, eintrag.wert());
    }

    /** Verwirft alles, was die Person selbst eingetragen hat. */
    @DeleteMapping("/dokumente/{nummer}/schreiben/{art}/felder")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void beginneNeu(
            @AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer, @PathVariable Schreibenart art) {
        bearbeitung.beginneNeu(ich.id(), nummer, art);
    }

    @GetMapping(path = "/dokumente/{nummer}/schreiben/{art}/datei", produces = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    ResponseEntity<Resource> datei(
            @AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer, @PathVariable Schreibenart art) {
        Datei datei = ansichten.datei(ich.id(), nummer, art);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .contentLength(datei.inhalt().length)
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename(datei.name(), StandardCharsets.UTF_8)
                                .build()
                                .toString())
                .body(new ByteArrayResource(datei.inhalt()));
    }

    /** @param druck fein genug für Papier. Mit Unterschrift steht es dann im Protokoll */
    @GetMapping(path = "/dokumente/{nummer}/schreiben/{art}/seiten/{nr}/bild", produces = MediaType.IMAGE_PNG_VALUE)
    byte[] bild(
            @AuthenticationPrincipal Angemeldet ich,
            @PathVariable long nummer,
            @PathVariable Schreibenart art,
            @PathVariable int nr,
            @RequestParam(defaultValue = "false") boolean druck) {
        return ansichten.bild(ich.id(), nummer, art, nr, druck);
    }

    /** Legt das Schreiben als PDF zum Dokument. */
    @PostMapping("/dokumente/{nummer}/schreiben/{art}/ablage")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void legeAb(@AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer, @PathVariable Schreibenart art)
            throws IOException, InterruptedException {
        bearbeitung.legeAb(ich.id(), nummer, art);
    }

    /** Vorschläge für Empfänger, Betreff und Text der E-Mail. */
    @GetMapping("/dokumente/{nummer}/schreiben/{art}/versand")
    Schreibenversand vorschlag(
            @AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer, @PathVariable Schreibenart art) {
        return bearbeitung.vorschlag(ich.id(), nummer, art);
    }

    @PostMapping("/dokumente/{nummer}/schreiben/{art}/versand")
    Schreibenemail bereiteVor(
            @AuthenticationPrincipal Angemeldet ich,
            @PathVariable long nummer,
            @PathVariable Schreibenart art,
            @RequestBody Anschreiben anschreiben)
            throws IOException, InterruptedException {
        return new Schreibenemail(bearbeitung.bereiteVor(ich.id(), nummer, art, anschreiben));
    }
}
