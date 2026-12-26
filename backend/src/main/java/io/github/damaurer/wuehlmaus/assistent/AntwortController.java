package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Antwortentwurf.Entwurf;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import io.github.damaurer.wuehlmaus.postfaecher.Postausgang;
import io.github.damaurer.wuehlmaus.postfaecher.Postausgang.Absender;
import io.github.damaurer.wuehlmaus.postfaecher.Posteingang;
import io.github.damaurer.wuehlmaus.postfaecher.Posteingang.Empfangen;
import io.github.damaurer.wuehlmaus.versand.Antwortbetreff;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Bereitet Antworten auf eigene E-Mails vor. Verschickt wird hier nichts, das geht nur über eine Versandkarte. */
@RestController
class AntwortController {

    /**
     * @param postfach in dem sie ankam und aus dem die Antwort hinausgeht
     * @param postfachAdresse dessen Adresse
     * @param senden ob dieses Postfach senden darf. Sonst gibt es nur einen Text zum Kopieren
     * @param empfaenger wohin die Antwort geht
     * @param betreff der Antwort
     * @param originalBetreff der beantworteten E-Mail
     * @param text ihr Anfang
     * @param entwurfHinweis warum gerade kein Entwurf entstehen kann. Fehlt, wenn es geht
     */
    record Antwortvorlage(
            UUID email,
            UUID postfach,
            String postfachAdresse,
            boolean senden,
            String empfaenger,
            String betreff,
            @Nullable String absender,
            @Nullable String originalBetreff,
            @Nullable Instant gesendetAm,
            @Nullable String text,
            @Nullable Text entwurfHinweis) {}

    /** @param auftrag was in der Antwort stehen soll */
    record Entwurfsauftrag(@Nullable String auftrag) {}

    private static final int AUFTRAG_HOECHSTENS = 1000;

    private final Posteingang posteingang;
    private final Postausgang postausgang;
    private final Antwortentwurf entwuerfe;

    AntwortController(Posteingang posteingang, Postausgang postausgang, Antwortentwurf entwuerfe) {
        this.posteingang = posteingang;
        this.postausgang = postausgang;
        this.entwuerfe = entwuerfe;
    }

    @GetMapping("/emails/{id}/antwort")
    Antwortvorlage vorlage(@AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id) {
        Empfangen email = finde(ich, id);
        Absender absender = Zugriff.alsDienst(() -> postausgang.absender(ich.id(), email.postfach()))
                .orElseThrow(NichtGefunden::new);
        return new Antwortvorlage(
                email.id(),
                email.postfach(),
                absender.adresse(),
                absender.erlaubt(),
                email.empfaenger(),
                Antwortbetreff.zu(email.betreff()),
                email.absender(),
                email.betreff(),
                email.gesendetAm(),
                email.text(),
                entwuerfe.hindernis().orElse(null));
    }

    /** Wartet nicht auf das LLM. Der Stand steht danach unter derselben Adresse. */
    @PostMapping("/emails/{id}/entwurf")
    Entwurf beginne(
            @AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id, @RequestBody Entwurfsauftrag angaben) {
        Empfangen email = finde(ich, id);
        String auftrag = angaben.auftrag() == null ? "" : angaben.auftrag().strip();
        if (auftrag.isEmpty() || auftrag.length() > AUFTRAG_HOECHSTENS) {
            throw new Abgelehnt(
                    HttpStatus.BAD_REQUEST, Text.von("antwort.fehler.auftrag", "hoechstens", AUFTRAG_HOECHSTENS));
        }
        return entwuerfe.beginne(ich.id(), email, auftrag);
    }

    @GetMapping("/emails/{id}/entwurf")
    Entwurf entwurf(@AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id) {
        return entwuerfe.stand(ich.id(), finde(ich, id).id()).orElseThrow(NichtGefunden::new);
    }

    private Empfangen finde(Angemeldet ich, UUID id) {
        return posteingang.finde(ich.id(), id).orElseThrow(NichtGefunden::new);
    }
}
