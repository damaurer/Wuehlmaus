package io.github.damaurer.wuehlmaus.kontobewegungen;

import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.kontobewegungen.Exportzuordnung.Exportansicht;
import io.github.damaurer.wuehlmaus.kontobewegungen.Exportzuordnung.Exportart;
import io.github.damaurer.wuehlmaus.kontobewegungen.Exportzuordnung.Exportvorschau;
import io.github.damaurer.wuehlmaus.kontobewegungen.Kontobewegungen.Kontouebersicht;
import io.github.damaurer.wuehlmaus.kontobewegungen.Kontobewegungen.Rechnungsbuchungen;
import io.github.damaurer.wuehlmaus.kontobewegungen.Zahlungsabgleich.Buchungsvorschlag;
import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class KontobewegungenController {

    /** @param passt {@code false}, wenn die Buchung nichts mit der Rechnung zu tun hat */
    record Buchungsentscheidung(boolean passt) {}

    private final Kontobewegungen kontobewegungen;
    private final Exportzuordnung exporte;

    KontobewegungenController(Kontobewegungen kontobewegungen, Exportzuordnung exporte) {
        this.kontobewegungen = kontobewegungen;
        this.exporte = exporte;
    }

    /**
     * Ohne Angabe nur aus eigenen Exporten. {@code alle} geht vor {@code verantwortlich} und das vor {@code besitzer}.
     *
     * @param suche wer das Geld bekommen oder geschickt hat
     */
    @GetMapping("/kontobewegungen")
    Kontouebersicht uebersicht(
            @AuthenticationPrincipal Angemeldet ich,
            @RequestParam(defaultValue = "false") boolean alle,
            @RequestParam(defaultValue = "false") boolean verantwortlich,
            @RequestParam(required = false) @Nullable UUID besitzer,
            @RequestParam(required = false) @Nullable String suche,
            @RequestParam(required = false) @Nullable LocalDate von,
            @RequestParam(required = false) @Nullable LocalDate bis) {
        return kontobewegungen.uebersicht(
                ich.id(), Vorfilter.von(ich.id(), alle, verantwortlich, besitzer), suche, von, bis);
    }

    /** Buchungen, die offene Rechnungen bezahlt haben könnten. Der Vorfilter meint die Rechnungen. */
    @GetMapping("/kontobewegungen/vorschlaege")
    List<Buchungsvorschlag> vorschlaege(
            @AuthenticationPrincipal Angemeldet ich,
            @RequestParam(defaultValue = "false") boolean alle,
            @RequestParam(defaultValue = "false") boolean verantwortlich,
            @RequestParam(required = false) @Nullable UUID besitzer) {
        return kontobewegungen.vorschlaege(ich.id(), Vorfilter.von(ich.id(), alle, verantwortlich, besitzer));
    }

    @GetMapping("/dokumente/{nummer}/buchungen")
    Rechnungsbuchungen buchungen(@AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer) {
        return kontobewegungen.zuRechnung(ich.id(), nummer);
    }

    @PutMapping("/dokumente/{nummer}/buchungen/{vorgang}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void entscheide(
            @AuthenticationPrincipal Angemeldet ich,
            @PathVariable long nummer,
            @PathVariable UUID vorgang,
            @RequestBody Buchungsentscheidung entscheidung) {
        kontobewegungen.entscheide(ich.id(), nummer, vorgang, entscheidung.passt());
    }

    @GetMapping("/dokumente/{nummer}/kontoexport")
    Exportansicht kontoexport(@AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer) {
        return exporte.zu(ich.id(), nummer);
    }

    @PutMapping("/dokumente/{nummer}/kontoexport")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void setzeKontoexport(
            @AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer, @RequestBody Exportart art) {
        exporte.setze(ich.id(), nummer, art.kontoexport());
    }

    /** Ändert nichts. */
    @PostMapping("/dokumente/{nummer}/kontoexport/vorschau")
    Exportvorschau vorschau(
            @AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer, @RequestBody Spaltenwahl wahl) {
        return exporte.vorschau(ich.id(), nummer, wahl);
    }

    /** Gilt für alle Exporte dieser Bank. */
    @PutMapping("/dokumente/{nummer}/kontoexport/spalten")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void ordneZu(@AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer, @RequestBody Spaltenwahl wahl) {
        exporte.ordneZu(ich.id(), nummer, wahl);
    }
}
