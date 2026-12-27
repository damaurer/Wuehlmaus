package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.ablage.AblageNichtErreichbar;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokumentliste;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Einzelheiten;
import io.github.damaurer.wuehlmaus.dokumente.Originale.Original;
import io.github.damaurer.wuehlmaus.dokumente.Papieroriginale.Originalzustand;
import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.NoSuchFileException;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.InputStreamResource;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/dokumente")
class DokumenteController {

    /** @param neueKategorie nur dann entsteht eine Kategorie, die es noch nicht gibt */
    record Ergaenzung(
            String titel,
            @Nullable String kategorie,
            @Nullable Boolean neueKategorie) {}

    /** @param ort wo es liegt, nur bei {@code BESTAETIGT} */
    record Originalangabe(Originalzustand zustand, @Nullable UUID ort) {}

    private final Dokumente dokumente;
    private final Originale originale;
    private final Papieroriginale papieroriginale;
    private final Papierkorb papierkorb;

    DokumenteController(
            Dokumente dokumente, Originale originale, Papieroriginale papieroriginale, Papierkorb papierkorb) {
        this.papierkorb = papierkorb;
        this.papieroriginale = papieroriginale;
        this.dokumente = dokumente;
        this.originale = originale;
    }

    /**
     * Ohne Angabe nur die eigenen Dokumente, mit {@code neuSeit} stattdessen die neuen, um die sich die Person
     * kümmert. {@code alle} geht vor {@code besitzer}.
     */
    @GetMapping
    Dokumentliste liste(
            @AuthenticationPrincipal Angemeldet ich,
            @RequestParam(defaultValue = "false") boolean alle,
            @RequestParam(required = false) @Nullable UUID besitzer,
            @RequestParam(required = false) @Nullable String verzeichnis,
            @RequestParam(required = false) @Nullable Instant neuSeit,
            @RequestParam(defaultValue = "0") int seite) {
        Vorfilter vonWem = neuSeit != null
                ? Vorfilter.fuerHinweise(alle, besitzer)
                : alle ? Vorfilter.ALLE : Vorfilter.von(besitzer == null ? ich.id() : besitzer);
        return dokumente.liste(ich.id(), vonWem, verzeichnis, neuSeit, seite);
    }

    @GetMapping("/{nummer}")
    Einzelheiten finde(@AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer) {
        return dokumente.einzelheiten(ich.id(), nummer);
    }

    /**
     * Titel und Kategorie, von Hand angegeben. Ohne Kategorie hat das Dokument danach keine. Die Antwort
     * 409 fragt nach, ob eine neue entstehen soll.
     */
    @PutMapping("/{nummer}/angaben")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void ergaenze(
            @AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer, @RequestBody Ergaenzung ergaenzung) {
        dokumente.ergaenze(
                ich.id(),
                nummer,
                ergaenzung.titel(),
                ergaenzung.kategorie(),
                Boolean.TRUE.equals(ergaenzung.neueKategorie()));
    }

    /**
     * Ob es das Dokument auf Papier gibt und wo es liegt. Geht mit {@code BESTAETIGT}, {@code UNBEKANNT}, {@code
     * NUR_DIGITAL} und {@code VERNICHTET}.
     */
    @PutMapping("/{nummer}/original")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void original(
            @AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer, @RequestBody Originalangabe angabe) {
        papieroriginale.gibAn(ich.id(), dokumente.finde(ich.id(), nummer).id(), angabe.zustand(), angabe.ort());
    }

    /** Legt die Datei kurz danach dorthin zurück, wo sie vor dieser Bewegung lag. */
    @PostMapping("/{nummer}/bewegungen/{bewegung}/ruecknahme")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void legeZurueck(@AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer, @PathVariable UUID bewegung) {
        dokumente.legeZurueck(ich.id(), nummer, bewegung);
    }

    /** Das Original zum Speichern. Es öffnet sich nie im Browser, denn darin könnten Skripte stecken. */
    @GetMapping(path = "/{nummer}/datei", produces = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    ResponseEntity<Resource> datei(@AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer)
            throws IOException {
        for (Original original : originale.zu(dokumente.finde(ich.id(), nummer).id())) {
            try {
                return ResponseEntity.ok()
                        .contentType(MediaType.APPLICATION_OCTET_STREAM)
                        .contentLength(original.groesse())
                        .header(
                                HttpHeaders.CONTENT_DISPOSITION,
                                ContentDisposition.attachment()
                                        .filename(original.name(), StandardCharsets.UTF_8)
                                        .build()
                                        .toString())
                        .body(new InputStreamResource(originale.oeffne(original)));
            } catch (NoSuchFileException e) {
                // Vielleicht liegt derselbe Inhalt noch woanders.
            } catch (AblageNichtErreichbar e) {
                throw nichtVerfuegbar(Text.von("dokument.fehler.ordnerNichtErreichbar"));
            }
        }
        throw nichtVerfuegbar(Text.von("dokument.fehler.dateiVerschwunden"));
    }

    private static Abgelehnt nichtVerfuegbar(Text text) {
        return new Abgelehnt(HttpStatus.SERVICE_UNAVAILABLE, text);
    }

    /** Es kommt in den Papierkorb, siehe {@link PapierkorbController}. */
    @DeleteMapping("/{nummer}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void loesche(@AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer) {
        papierkorb.loesche(ich.id(), nummer);
    }
}
