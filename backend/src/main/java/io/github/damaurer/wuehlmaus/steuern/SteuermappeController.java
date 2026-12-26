package io.github.damaurer.wuehlmaus.steuern;

import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import io.github.damaurer.wuehlmaus.steuern.Belegwuensche.Wunsch;
import io.github.damaurer.wuehlmaus.steuern.Steuermappen.Belegauskunft;
import io.github.damaurer.wuehlmaus.steuern.Steuermappen.Steuermappe;
import io.github.damaurer.wuehlmaus.steuern.Steuerpaket.Paket;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class SteuermappeController {

    /**
     * @param thema fehlt, wenn das der App gelten soll, ebenso {@code jahr} und {@code betrag}. Zählt alles nur beim
     *     Aufnehmen
     */
    record Belegwunsch(
            Wunsch wunsch,
            @Nullable Steuerthema thema,
            @Nullable Integer jahr,
            @Nullable BigDecimal betrag) {}

    /** @param erwartet {@code false}, wenn im Jahr darauf keiner mehr kommt */
    record Nachfolgerwunsch(boolean erwartet) {}

    private final Steuermappen mappen;
    private final Steuerpaket paket;

    SteuermappeController(Steuermappen mappen, Steuerpaket paket) {
        this.mappen = mappen;
        this.paket = paket;
    }

    /** Ohne Jahr das, um das es gerade meist geht. Zum Rest siehe {@link Vorfilter}. */
    @GetMapping("/steuermappe")
    Steuermappe zeige(
            @AuthenticationPrincipal Angemeldet ich,
            @RequestParam(required = false) @Nullable Integer jahr,
            @RequestParam(defaultValue = "false") boolean alle,
            @RequestParam(defaultValue = "false") boolean verantwortlich,
            @RequestParam(required = false) @Nullable UUID besitzer) {
        return mappen.zeige(ich.id(), Vorfilter.von(ich.id(), alle, verantwortlich, besitzer), jahr);
    }

    /** Dieselben Belege wie {@link #zeige}, ohne die Vorschläge, als ZIP mit Inhaltsverzeichnis. */
    @GetMapping("/steuermappe/{jahr}/paket")
    void packe(
            @AuthenticationPrincipal Angemeldet ich,
            @PathVariable int jahr,
            @RequestParam(defaultValue = "false") boolean alle,
            @RequestParam(defaultValue = "false") boolean verantwortlich,
            @RequestParam(required = false) @Nullable UUID besitzer,
            HttpServletResponse antwort)
            throws IOException {
        Paket fertig = paket.stelleZusammen(ich.id(), Vorfilter.von(ich.id(), alle, verantwortlich, besitzer), jahr);
        antwort.setContentType("application/zip");
        antwort.setHeader(
                HttpHeaders.CONTENT_DISPOSITION,
                ContentDisposition.attachment()
                        .filename("Steuermappe %d.zip".formatted(jahr))
                        .build()
                        .toString());
        paket.schreibe(fertig, antwort.getOutputStream());
    }

    @GetMapping("/dokumente/{nummer}/steuerbeleg")
    Belegauskunft zu(@AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer) {
        return mappen.zu(ich.id(), nummer);
    }

    @PutMapping("/dokumente/{nummer}/steuerbeleg")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void entscheide(
            @AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer, @RequestBody Belegwunsch wunsch) {
        mappen.entscheide(ich.id(), nummer, wunsch.wunsch(), wunsch.thema(), wunsch.jahr(), wunsch.betrag());
    }

    /** Die Nummer ist die des Belegs vom Jahr davor. */
    @PutMapping("/dokumente/{nummer}/steuerbeleg/nachfolger")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void setzeNachfolger(
            @AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer, @RequestBody Nachfolgerwunsch wunsch) {
        mappen.setzeOhneNachfolger(ich.id(), nummer, !wunsch.erwartet());
    }
}
