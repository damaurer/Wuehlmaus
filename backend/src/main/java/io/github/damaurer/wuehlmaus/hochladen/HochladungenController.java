package io.github.damaurer.wuehlmaus.hochladen;

import io.github.damaurer.wuehlmaus.hochladen.Hochladungen.Hochladebeginn;
import io.github.damaurer.wuehlmaus.hochladen.Hochladungen.Hochladefortschritt;
import io.github.damaurer.wuehlmaus.hochladen.Hochladungen.Hochladestand;
import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Dateien aus dem Browser. Jede Person erreicht nur ihre eigenen. */
@RestController
@RequestMapping("/hochladungen")
class HochladungenController {

    /**
     * @param stapel denkt sich der Browser aus, für alles, was die Person auf einmal auswählt
     * @param name bei ganzen Ordnern mit dem Pfad darin
     * @param kennung daran erkennt der Browser dieselbe Datei wieder
     */
    record NeueHochladung(UUID stapel, String name, String kennung, long groesse) {}

    private final Hochladungen hochladungen;

    HochladungenController(Hochladungen hochladungen) {
        this.hochladungen = hochladungen;
    }

    @PostMapping
    Hochladebeginn beginne(@AuthenticationPrincipal Angemeldet ich, @RequestBody NeueHochladung neu) {
        return hochladungen.beginne(ich.id(), neu.stapel(), neu.name(), neu.kennung(), neu.groesse());
    }

    /** Größere Stücke lehnt schon nginx ab. */
    @PutMapping(path = "/{id}/inhalt", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    Hochladefortschritt nimmStueck(
            @AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id, @RequestParam long ab, InputStream inhalt)
            throws IOException {
        return hochladungen.nimmStueck(ich.id(), id, ab, inhalt.readNBytes(Hochladungen.STUECK + 1));
    }

    @GetMapping("/stapel/{stapel}")
    Hochladestand stand(@AuthenticationPrincipal Angemeldet ich, @PathVariable UUID stapel) {
        return hochladungen.stand(ich.id(), stapel);
    }

    /** Verwirft, was noch nicht ganz übertragen ist. */
    @DeleteMapping("/stapel/{stapel}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void brichAb(@AuthenticationPrincipal Angemeldet ich, @PathVariable UUID stapel) {
        hochladungen.brichAb(ich.id(), stapel);
    }
}
