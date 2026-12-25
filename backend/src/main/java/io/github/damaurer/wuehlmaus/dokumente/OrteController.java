package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.dokumente.Orte.Ort;
import io.github.damaurer.wuehlmaus.dokumente.Orte.Ortsart;
import io.github.damaurer.wuehlmaus.dokumente.Ortsinhalte.Ortsinhalt;
import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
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
@RequestMapping("/orte")
class OrteController {

    /** @param elternId fehlt für die oberste Ebene */
    record NeuerOrt(@Nullable UUID elternId, String name, Ortsart art) {}

    record GeaenderterOrt(String name, Ortsart art) {}

    /** @param bestaetigt auch wenn dort noch Dokumente liegen */
    record Entfernung(@Nullable Boolean bestaetigt) {}

    private final Orte orte;
    private final Ortsinhalte inhalte;
    private final Etiketten etiketten;

    OrteController(Orte orte, Ortsinhalte inhalte, Etiketten etiketten) {
        this.orte = orte;
        this.inhalte = inhalte;
        this.etiketten = etiketten;
    }

    @GetMapping
    List<Ort> alle() {
        return orte.alle();
    }

    /**
     * Was dort und in allem darin auf Papier liegt. Ohne Angabe nur die eigenen Dokumente. {@code alle} geht vor
     * {@code besitzer}.
     */
    @GetMapping("/{nummer}/inhalt")
    Ortsinhalt inhalt(
            @AuthenticationPrincipal Angemeldet ich,
            @PathVariable long nummer,
            @RequestParam(defaultValue = "false") boolean alle,
            @RequestParam(required = false) @Nullable UUID besitzer,
            @RequestParam(defaultValue = "0") int seite) {
        return inhalte.zu(ich.id(), nummer, alle ? null : besitzer == null ? ich.id() : besitzer, seite);
    }

    /**
     * Ein PDF mit einem Etikett je Ort, in dieser Reihenfolge.
     *
     * @param ort Nummern der Orte
     */
    @GetMapping(path = "/etiketten", produces = MediaType.APPLICATION_PDF_VALUE)
    ResponseEntity<byte[]> etiketten(@RequestParam List<Long> ort, HttpServletRequest anfrage) {
        // Nur im Host steht die Adresse samt Port so, wie der Browser sie kennt.
        String adresse = anfrage.getScheme() + "://" + anfrage.getHeader(HttpHeaders.HOST);
        return ResponseEntity.ok()
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename("Etiketten.pdf")
                                .build()
                                .toString())
                .body(etiketten.pdf(ort, adresse));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void legeAn(@AuthenticationPrincipal Angemeldet ich, @RequestBody NeuerOrt ort) {
        orte.legeAn(ich.id(), ort.elternId(), ort.name(), ort.art());
    }

    @PutMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void aendere(@AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id, @RequestBody GeaenderterOrt ort) {
        orte.aendere(ich.id(), id, ort.name(), ort.art());
    }

    /** Die Antwort 409 fragt nach, wenn dort noch Dokumente liegen, die die Person sieht. */
    @PostMapping("/{id}/entfernung")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void entferne(@AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id, @RequestBody Entfernung entfernung) {
        orte.entferne(ich.id(), id, Boolean.TRUE.equals(entfernung.bestaetigt()));
    }
}
