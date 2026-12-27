package io.github.damaurer.wuehlmaus.betrieb;

import io.github.damaurer.wuehlmaus.ablage.Dateiablage;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Wartende;
import io.github.damaurer.wuehlmaus.einlesen.Bestandsueberwachung;
import io.github.damaurer.wuehlmaus.einlesen.Eingangsueberwachung;
import io.github.damaurer.wuehlmaus.einlesen.Ordnerueberwachung;
import io.github.damaurer.wuehlmaus.modelle.EingebautesModell;
import io.github.damaurer.wuehlmaus.modelle.Ersatzbetrieb;
import io.github.damaurer.wuehlmaus.modelle.Ersatzmodell;
import io.github.damaurer.wuehlmaus.modelle.Llm;
import io.github.damaurer.wuehlmaus.modelle.Weckdienst;
import io.github.damaurer.wuehlmaus.modelle.Weckdienst.LlmPc;
import io.github.damaurer.wuehlmaus.personen.Anbieter;
import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import io.github.damaurer.wuehlmaus.personen.Person;
import io.github.damaurer.wuehlmaus.sicherung.Sicherungen;
import io.github.damaurer.wuehlmaus.websuche.Websuche;
import io.github.damaurer.wuehlmaus.zugaenge.Ausgang;
import io.github.damaurer.wuehlmaus.zugaenge.Zugaenge;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.boot.health.contributor.Status;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Zustand für die Startseite. Alles unter /actuator leitet nginx nicht weiter. */
@RestController
class ZustandController {

    /**
     * Hinweise nennen, was eingeschränkt ist, obwohl die Anwendung läuft. Ohne Anmeldung bleiben sie
     * leer: Einen Gast im WLAN gehen sie nichts an.
     *
     * @param ersatzmodell steht nur da, solange das Ersatzmodell antwortet
     * @param ersatzbetrieb steht nur da, solange kein eingestelltes LLM zu gebrauchen ist
     * @param websuche ob sie eingerichtet ist
     */
    record Zustand(
            boolean bereit,
            List<Text> hinweise,
            @Nullable Text ersatzmodell,
            @Nullable Ersatzstand ersatzbetrieb,
            boolean websuche) {}

    /**
     * Was ohne das LLM liegen bleibt. Gezählt sind Dokumente, die die Person sehen darf.
     *
     * @param fehltSeit fehlt, wenn keines eingestellt ist
     * @param uebernimmtAb bis dahin wartet das Einordnen, danach übernimmt es das Ersatzmodell. Fehlt ohne
     *     eingestelltes LLM und wenn das Ersatzmodell nicht bereit ist
     * @param uebernommen das Ersatzmodell ordnet gerade ein
     * @param einordnen warten auf ihren Ordner
     * @param auslesen warten darauf, dass das LLM Beträge und Fristen ausliest
     * @param nachpruefen hat das Ersatzmodell eingeordnet, das LLM prüft es noch nach
     * @param llmPc steht da, wenn das LLM nur schläft und geweckt wird, sobald es gebraucht wird
     */
    record Ersatzstand(
            @Nullable Instant fehltSeit,
            @Nullable Instant uebernimmtAb,
            boolean uebernommen,
            long einordnen,
            long auslesen,
            long nachpruefen,
            @Nullable LlmPc llmPc) {}

    private final HealthEndpoint gesundheit;
    private final Zugaenge zugaenge;
    private final Dateiablage dateiablage;
    private final Bestandsueberwachung bestand;
    private final Eingangsueberwachung eingang;
    private final Ordnerueberwachung ordner;
    private final Ausgang ausgang;
    private final Llm llm;
    private final EingebautesModell eingebautesModell;
    private final Ersatzmodell ersatzmodell;
    private final Ersatzbetrieb ersatzbetrieb;
    private final Weckdienst weckdienst;
    private final Wartende wartende;
    private final Auftraege auftraege;
    private final Sicherungen sicherungen;
    private final Websuche websuche;
    private final Zugriffssperre sperre;
    private final Anbieter anbieter;

    ZustandController(
            HealthEndpoint gesundheit,
            Zugaenge zugaenge,
            Dateiablage dateiablage,
            Bestandsueberwachung bestand,
            Eingangsueberwachung eingang,
            Ordnerueberwachung ordner,
            Ausgang ausgang,
            Llm llm,
            EingebautesModell eingebautesModell,
            Ersatzmodell ersatzmodell,
            Ersatzbetrieb ersatzbetrieb,
            Weckdienst weckdienst,
            Wartende wartende,
            Auftraege auftraege,
            Sicherungen sicherungen,
            Websuche websuche,
            Zugriffssperre sperre,
            Anbieter anbieter) {
        this.gesundheit = gesundheit;
        this.zugaenge = zugaenge;
        this.dateiablage = dateiablage;
        this.bestand = bestand;
        this.eingang = eingang;
        this.ordner = ordner;
        this.ausgang = ausgang;
        this.llm = llm;
        this.eingebautesModell = eingebautesModell;
        this.ersatzmodell = ersatzmodell;
        this.ersatzbetrieb = ersatzbetrieb;
        this.weckdienst = weckdienst;
        this.wartende = wartende;
        this.auftraege = auftraege;
        this.sicherungen = sicherungen;
        this.websuche = websuche;
        this.sperre = sperre;
        this.anbieter = anbieter;
    }

    @GetMapping("/zustand")
    Zustand zustand(@AuthenticationPrincipal @Nullable Angemeldet person) {
        boolean bereit = Status.UP.equals(gesundheit.health().getStatus());
        if (person == null) {
            return new Zustand(bereit, List.of(), null, null, false);
        }
        // Ohne Datenbank ist nichts bereit, dann ließe sich auch nicht nach Aufträgen und Sicherungen fragen.
        Optional<Text> gescheitert = bereit ? Zugriff.alsDienst(auftraege::hinweis) : Optional.empty();
        Optional<Text> sicherung = bereit ? Zugriff.alsDienst(sicherungen::hinweis) : Optional.empty();
        LlmPc llmPc = weckdienst.schlaeft().orElse(null);
        boolean verwalter = person.rolle() == Person.Rolle.VERWALTER;
        Optional<Text> vonAussen = verwalter ? sperre.hinweis() : Optional.empty();
        Optional<Text> anmeldedienst = verwalter ? anbieter.hinweis() : Optional.empty();
        return new Zustand(
                bereit,
                Stream.of(
                                vonAussen,
                                anmeldedienst,
                                zugaenge.hinweis(),
                                dateiablage.hinweis(),
                                bestand.hinweis(),
                                eingang.hinweis(),
                                ordner.hinweis(),
                                ausgang.hinweis(),
                                llm.hinweis().filter(hinweis -> llmPc == null),
                                weckdienst.hinweis(),
                                eingebautesModell.hinweis(),
                                ersatzmodell.hinweis(),
                                sicherung,
                                gescheitert)
                        .flatMap(Optional::stream)
                        .toList(),
                ersatzmodell.aktiv().filter(aktiv -> llmPc == null).orElse(null),
                bereit ? ersatzstand(person.id(), llmPc) : null,
                bereit && websuche.eingerichtet());
    }

    /** Während das LLM nur geprüft wird, steht noch nicht fest, ob es fehlt. */
    private @Nullable Ersatzstand ersatzstand(UUID ich, @Nullable LlmPc llmPc) {
        Optional<Instant> fehltSeit = ersatzbetrieb.fehltSeit();
        if (llm.bereit() || llm.eingestellt() && fehltSeit.isEmpty() && llmPc == null) {
            return null;
        }
        Map<String, Long> anzahl = Zugriff.alsDienst(() -> wartende.aufDasLlm(ich));
        return new Ersatzstand(
                fehltSeit.orElse(null),
                ersatzbetrieb.uebernimmtAb().filter(ab -> ersatzmodell.bereit()).orElse(null),
                ersatzbetrieb.ersatzBereit(),
                anzahl.getOrDefault("dokument_einordnen", 0L),
                anzahl.getOrDefault("fakten_auslesen", 0L),
                anzahl.getOrDefault("einordnung_nachpruefen", 0L),
                llmPc);
    }
}
