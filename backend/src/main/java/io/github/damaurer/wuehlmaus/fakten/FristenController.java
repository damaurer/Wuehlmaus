package io.github.damaurer.wuehlmaus.fakten;

import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.fakten.Fristen.Fristart;
import io.github.damaurer.wuehlmaus.fakten.Fristen.Fristenliste;
import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class FristenController {

    /** @param erledigt {@code false} öffnet sie wieder */
    record Fristzustand(boolean erledigt) {}

    private final Fristen fristen;
    private final Fristerledigung erledigung;
    private final Kalenderdatei kalenderdatei;

    FristenController(Fristen fristen, Fristerledigung erledigung, Kalenderdatei kalenderdatei) {
        this.fristen = fristen;
        this.erledigung = erledigung;
        this.kalenderdatei = kalenderdatei;
    }

    /**
     * Ohne Angabe die offenen aus eigenen Dokumenten. {@code alle} geht vor {@code verantwortlich} und das vor {@code
     * besitzer}.
     *
     * @param erledigt stattdessen die erledigten
     * @param neuSeit nur, was die Zusammenfassung beim Öffnen als neu gemeldet hat
     */
    @GetMapping("/fristen")
    Fristenliste liste(
            @AuthenticationPrincipal Angemeldet ich,
            @RequestParam(required = false) @Nullable Fristart art,
            @RequestParam(defaultValue = "false") boolean alle,
            @RequestParam(defaultValue = "false") boolean verantwortlich,
            @RequestParam(required = false) @Nullable UUID besitzer,
            @RequestParam(defaultValue = "false") boolean erledigt,
            @RequestParam(required = false) @Nullable Instant neuSeit) {
        Vorfilter vorfilter = Vorfilter.von(ich.id(), alle, verantwortlich, besitzer);
        return erledigt
                ? fristen.erledigte(ich.id(), vorfilter, art)
                : neuSeit != null
                        ? Fristen.nurArt(fristen.neue(ich.id(), vorfilter, neuSeit), art)
                        : fristen.liste(ich.id(), vorfilter, art);
    }

    @PutMapping("/dokumente/{nummer}/fristen/{angabe}/erledigt")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void setzeErledigt(
            @AuthenticationPrincipal Angemeldet ich,
            @PathVariable long nummer,
            @PathVariable UUID angabe,
            @RequestBody Fristzustand zustand) {
        erledigung.setze(ich.id(), nummer, angabe, zustand.erledigt());
    }

    /** Für den Kalender auf dem Handy oder PC. */
    @GetMapping(path = "/dokumente/{nummer}/fristen/{angabe}/kalender", produces = Kalenderdatei.TYP)
    ResponseEntity<byte[]> kalender(
            @AuthenticationPrincipal Angemeldet ich,
            @PathVariable long nummer,
            @PathVariable UUID angabe,
            HttpServletRequest anfrage) {
        // Nur im Host steht die Adresse samt Port so, wie der Browser sie kennt.
        String adresse = anfrage.getScheme() + "://" + anfrage.getHeader(HttpHeaders.HOST);
        return ResponseEntity.ok()
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename("Frist.ics")
                                .build()
                                .toString())
                .body(kalenderdatei
                        .schreibe(fristen.finde(ich.id(), nummer, angabe), adresse)
                        .getBytes(StandardCharsets.UTF_8));
    }
}
