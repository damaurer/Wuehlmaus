package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.assistent.Antwortlauf.Stand;
import io.github.damaurer.wuehlmaus.assistent.Antwortlauf.Weckstand;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Gespraech;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Gespraechszeile;
import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/gespraeche")
class GespraecheController {

    /** Öfter als nginx nach 60 Sekunden ohne Daten die Verbindung trennt. Dabei fällt auch auf, wer weg ist. */
    private static final Duration LEBENSZEICHEN = Duration.ofSeconds(15);

    record Frage(String text) {

        /** Ohne den Text. */
        @Override
        public String toString() {
            return "Frage";
        }
    }

    /** @param ab so viele Zeichen der Antwort stehen davor */
    record Textteil(int ab, String text) {}

    private final Gespraeche gespraeche;
    private final JsonMapper json;

    GespraecheController(Gespraeche gespraeche, JsonMapper json) {
        this.gespraeche = gespraeche;
        this.json = json;
    }

    @GetMapping
    List<Gespraechszeile> liste(@AuthenticationPrincipal Angemeldet ich) {
        return gespraeche.liste(ich.id());
    }

    @GetMapping("/{id}")
    Gespraech lies(@AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id) {
        return gespraeche.lies(ich.id(), id);
    }

    /** Beginnt ein Gespräch mit einer Frage. */
    @PostMapping
    Gespraech beginne(@AuthenticationPrincipal Angemeldet ich, @RequestBody Frage frage) {
        return gespraeche.frage(ich.id(), null, frage.text());
    }

    @PostMapping("/{id}/fragen")
    Gespraech frage(@AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id, @RequestBody Frage frage) {
        return gespraeche.frage(ich.id(), id, frage.text());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void loesche(@AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id) {
        gespraeche.loesche(ich.id(), id);
    }

    @PostMapping("/{id}/antworten/{nachricht}/abbruch")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void brichAb(@AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id, @PathVariable UUID nachricht) {
        gespraeche.brichAb(ich.id(), id, nachricht);
    }

    /** Nicht länger warten, bis der PC mit dem LLM hochgefahren ist. */
    @PostMapping("/{id}/antworten/{nachricht}/kurz")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void antworteKurz(@AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id, @PathVariable UUID nachricht) {
        gespraeche.antworteKurz(ich.id(), id, nachricht);
    }

    /**
     * Die Antwort als Server-Sent Events, immer von Anfang an: erst {@code karten} mit den
     * gefundenen Dokumenten, dann {@code text}, so oft es neuen gibt, am Schluss {@code ende} mit der ganzen Nachricht.
     * Muss die Antwort auf den PC mit dem LLM warten, kommt vorher {@code wecken}, und noch einmal, wenn das vorbei ist.
     */
    @GetMapping(path = "/{id}/antworten/{nachricht}", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    void verfolge(
            @AuthenticationPrincipal Angemeldet ich,
            @PathVariable UUID id,
            @PathVariable UUID nachricht,
            HttpServletResponse antwort)
            throws InterruptedException {
        var zuschauer = gespraeche.verfolge(ich.id(), id, nachricht, LEBENSZEICHEN);
        antwort.setContentType(MediaType.TEXT_EVENT_STREAM_VALUE);
        antwort.setCharacterEncoding(StandardCharsets.UTF_8);
        antwort.setHeader("X-Accel-Buffering", "no"); // nginx soll nicht sammeln
        try {
            boolean mitKarten = false;
            int ab = 0;
            Weckstand wecken = Weckstand.NICHT;
            Stand stand;
            sende(antwort, ":\n\n");
            do {
                stand = zuschauer.warte(mitKarten, ab, wecken);
                if (stand.karten() != null) {
                    sende(antwort, "karten", stand.karten());
                    mitKarten = true;
                }
                if (stand.wecken() != null) {
                    sende(antwort, "wecken", stand.wecken());
                    wecken = stand.wecken();
                }
                if (!stand.neu().isEmpty()) {
                    sende(antwort, "text", new Textteil(ab, stand.neu()));
                    ab += stand.neu().length();
                } else if (stand.karten() == null && stand.wecken() == null && stand.ende() == null) {
                    sende(antwort, ":\n\n");
                }
            } while (stand.ende() == null);
            sende(antwort, "ende", stand.ende());
        } catch (IOException e) {
            // Das Gerät ist weg. Die Antwort entsteht trotzdem weiter.
        }
    }

    private void sende(HttpServletResponse antwort, String art, Object inhalt) throws IOException {
        sende(antwort, "event: " + art + "\ndata: " + json.writeValueAsString(inhalt) + "\n\n");
    }

    private static void sende(HttpServletResponse antwort, String text) throws IOException {
        antwort.getOutputStream().write(text.getBytes(StandardCharsets.UTF_8));
        antwort.flushBuffer();
    }
}
