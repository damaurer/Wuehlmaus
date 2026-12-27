package io.github.damaurer.wuehlmaus.websuche;

import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import io.github.damaurer.wuehlmaus.websuche.Suchdienst.Webtreffer;
import io.github.damaurer.wuehlmaus.websuche.Websuche.Persoenliches;
import io.github.damaurer.wuehlmaus.websuche.Websucheinstellung.Anbieter;
import io.github.damaurer.wuehlmaus.websuche.Websucheinstellungen.Websuchuebersicht;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Einstellen darf nur der Verwalter, das prüft {@link Websucheinstellungen}. Suchen dürfen alle. */
@RestController
@RequestMapping("/websuche")
class WebsucheController {

    record NeueWebsuche(
            Anbieter anbieter,
            @Nullable String adresse,
            @Nullable String schluessel,
            boolean bestaetigt) {

        /** Ohne den Schlüssel. */
        @Override
        public String toString() {
            return "NeueWebsuche";
        }
    }

    /** @param zugelassen Stellen aus dem Suchtext, die trotz des Hinweises hinausdürfen */
    record Suchtext(String text, @Nullable Set<String> zugelassen) {

        /** Ohne den Text. */
        @Override
        public String toString() {
            return "Suchtext";
        }
    }

    record Probesuche(int treffer) {}

    private final Websuche websuche;
    private final Websucheinstellungen einstellungen;

    WebsucheController(Websuche websuche, Websucheinstellungen einstellungen) {
        this.websuche = websuche;
        this.einstellungen = einstellungen;
    }

    @GetMapping
    Websuchuebersicht uebersicht() {
        return einstellungen.uebersicht();
    }

    @PutMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void speichere(@AuthenticationPrincipal Angemeldet ich, @RequestBody NeueWebsuche neu) {
        einstellungen.speichere(ich.id(), neu.anbieter(), neu.adresse(), neu.schluessel(), neu.bestaetigt());
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void entferne(@AuthenticationPrincipal Angemeldet ich) {
        einstellungen.entferne(ich.id());
    }

    @PostMapping("/probe")
    Probesuche probiere() {
        return new Probesuche(websuche.probiere());
    }

    /** Was in einem Suchtext persönlich ist. Der Text bleibt im Haus. */
    @PostMapping("/pruefung")
    List<Persoenliches> pruefe(@AuthenticationPrincipal Angemeldet ich, @RequestBody Suchtext suchtext) {
        return websuche.pruefe(ich.id(), suchtext.text());
    }

    /** Die einzige Stelle, an der ein Suchtext einer Person das Haus verlässt. */
    @PostMapping("/karten/{id}/suche")
    List<Webtreffer> suche(
            @AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id, @RequestBody Suchtext suchtext) {
        return websuche.suche(ich.id(), id, suchtext.text(), suchtext.zugelassen());
    }
}
