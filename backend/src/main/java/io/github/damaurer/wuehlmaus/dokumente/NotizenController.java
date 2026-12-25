package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.dokumente.Verschieben.Besitz;
import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Lesen lassen sie sich wie jedes Dokument, siehe {@link DokumenteController}. */
@RestController
@RequestMapping("/notizen")
class NotizenController {

    /**
     * @param besitzer wem sie gehört, ohne Angabe der Person selbst
     * @param gemeinsam sie gehört allen, geht vor {@code besitzer}
     */
    record NeueNotiz(
            String text, @Nullable UUID besitzer, @Nullable Boolean gemeinsam) {}

    record AngelegteNotiz(long nummer) {}

    /** @param bisher der Text, den die Person vor sich hatte */
    record Notizaenderung(String bisher, String text) {}

    private final Notizen notizen;

    NotizenController(Notizen notizen) {
        this.notizen = notizen;
    }

    @PostMapping
    AngelegteNotiz legeAn(@AuthenticationPrincipal Angemeldet ich, @RequestBody NeueNotiz notiz) {
        UUID besitzer =
                Boolean.TRUE.equals(notiz.gemeinsam()) ? null : notiz.besitzer() == null ? ich.id() : notiz.besitzer();
        return new AngelegteNotiz(notizen.legeAn(ich.id(), notiz.text(), new Besitz(besitzer)));
    }

    /** Die Antwort 409 heißt auch, dass inzwischen jemand anderes sie geändert hat. */
    @PutMapping("/{nummer}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void aendere(
            @AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer, @RequestBody Notizaenderung notiz) {
        notizen.aendere(ich.id(), nummer, notiz.bisher(), notiz.text());
    }

    @DeleteMapping("/{nummer}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void loesche(@AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer) {
        notizen.loesche(ich.id(), nummer);
    }

    /** Nur für die Person, die sie gelöscht hat, höchstens 30 Tage lang. */
    @PostMapping("/{nummer}/wiederherstellung")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void stelleWiederHer(@AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer) {
        notizen.stelleWiederHer(ich.id(), nummer);
    }
}
