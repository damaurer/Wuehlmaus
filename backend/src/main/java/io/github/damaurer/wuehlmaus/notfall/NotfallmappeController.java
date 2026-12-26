package io.github.damaurer.wuehlmaus.notfall;

import io.github.damaurer.wuehlmaus.notfall.Notfalleintraege.Wunsch;
import io.github.damaurer.wuehlmaus.notfall.Notfallmappen.Eintragsauskunft;
import io.github.damaurer.wuehlmaus.notfall.Notfallmappen.Notfallmappe;
import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import java.io.IOException;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Jede Person sieht und ändert nur ihren eigenen Teil. */
@RestController
class NotfallmappeController {

    /** @param imHaushalt Namen aller, deren Teil in der Mappe des Haushalts steht */
    record Mappenansicht(Notfallmappe mappe, List<String> imHaushalt) {}

    /** @param zugangsdaten wo sie liegen, nie sie selbst */
    record Einrichtungswunsch(
            @Nullable String zugangsdaten, @Nullable String hinweise, boolean haushalt) {}

    /**
     * @param thema fehlt, wenn gelten soll, was die App erkennt. Zählt nur beim Aufnehmen, ebenso der Rest
     * @param kopie das Dokument liegt der Mappe bei
     * @param beschraenktes auch wenn es beschränkt ist
     */
    record Eintragswunsch(Wunsch wunsch, @Nullable Notfallthema thema, boolean kopie, boolean beschraenktes) {}

    private final Notfallmappen mappen;
    private final Mappenteile teile;

    NotfallmappeController(Notfallmappen mappen, Mappenteile teile) {
        this.mappen = mappen;
        this.teile = teile;
    }

    @GetMapping("/notfallmappe")
    Mappenansicht zeige(@AuthenticationPrincipal Angemeldet ich) {
        return new Mappenansicht(mappen.zeige(ich.id()), teile.imHaushalt());
    }

    @PutMapping("/notfallmappe")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void richteEin(@AuthenticationPrincipal Angemeldet ich, @RequestBody Einrichtungswunsch wunsch) {
        mappen.richteEin(ich.id(), wunsch.zugangsdaten(), wunsch.hinweise(), wunsch.haushalt());
    }

    @DeleteMapping("/notfallmappe")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void loeseAuf(@AuthenticationPrincipal Angemeldet ich) {
        mappen.loeseAuf(ich.id());
    }

    /** @param haushalt alle freigegebenen Teile statt nur des eigenen */
    @GetMapping("/notfallmappe/pdf")
    ResponseEntity<byte[]> drucke(
            @AuthenticationPrincipal Angemeldet ich, @RequestParam(defaultValue = "false") boolean haushalt)
            throws IOException {
        byte[] pdf = haushalt ? teile.haushalt() : teile.eigene(ich.id());
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename(haushalt ? "Notfallmappe Haushalt.pdf" : "Notfallmappe.pdf")
                                .build()
                                .toString())
                .body(pdf);
    }

    @GetMapping("/dokumente/{nummer}/notfallmappe")
    Eintragsauskunft zu(@AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer) {
        return mappen.zu(ich.id(), nummer);
    }

    @PutMapping("/dokumente/{nummer}/notfallmappe")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void entscheide(
            @AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer, @RequestBody Eintragswunsch wunsch) {
        mappen.entscheide(ich.id(), nummer, wunsch.wunsch(), wunsch.thema(), wunsch.kopie(), wunsch.beschraenktes());
    }
}
