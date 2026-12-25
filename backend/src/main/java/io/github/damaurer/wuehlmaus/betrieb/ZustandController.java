package io.github.damaurer.wuehlmaus.betrieb;

import io.github.damaurer.wuehlmaus.ablage.Dateiablage;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.einlesen.Bestandsueberwachung;
import io.github.damaurer.wuehlmaus.einlesen.Eingangsueberwachung;
import io.github.damaurer.wuehlmaus.modelle.EingebautesModell;
import io.github.damaurer.wuehlmaus.modelle.Ersatzmodell;
import io.github.damaurer.wuehlmaus.modelle.Llm;
import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import io.github.damaurer.wuehlmaus.personen.Person;
import io.github.damaurer.wuehlmaus.sicherung.Sicherungen;
import io.github.damaurer.wuehlmaus.zugaenge.Ausgang;
import io.github.damaurer.wuehlmaus.zugaenge.Zugaenge;
import java.util.List;
import java.util.Optional;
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
     */
    record Zustand(
            boolean bereit, List<Text> hinweise, @Nullable Text ersatzmodell) {}

    private final HealthEndpoint gesundheit;
    private final Zugaenge zugaenge;
    private final Dateiablage dateiablage;
    private final Bestandsueberwachung bestand;
    private final Eingangsueberwachung eingang;
    private final Ausgang ausgang;
    private final Llm llm;
    private final EingebautesModell eingebautesModell;
    private final Ersatzmodell ersatzmodell;
    private final Auftraege auftraege;
    private final Sicherungen sicherungen;
    private final Zugriffssperre sperre;

    ZustandController(
            HealthEndpoint gesundheit,
            Zugaenge zugaenge,
            Dateiablage dateiablage,
            Bestandsueberwachung bestand,
            Eingangsueberwachung eingang,
            Ausgang ausgang,
            Llm llm,
            EingebautesModell eingebautesModell,
            Ersatzmodell ersatzmodell,
            Auftraege auftraege,
            Sicherungen sicherungen,
            Zugriffssperre sperre) {
        this.gesundheit = gesundheit;
        this.zugaenge = zugaenge;
        this.dateiablage = dateiablage;
        this.bestand = bestand;
        this.eingang = eingang;
        this.ausgang = ausgang;
        this.llm = llm;
        this.eingebautesModell = eingebautesModell;
        this.ersatzmodell = ersatzmodell;
        this.auftraege = auftraege;
        this.sicherungen = sicherungen;
        this.sperre = sperre;
    }

    @GetMapping("/zustand")
    Zustand zustand(@AuthenticationPrincipal @Nullable Angemeldet person) {
        boolean bereit = Status.UP.equals(gesundheit.health().getStatus());
        if (person == null) {
            return new Zustand(bereit, List.of(), null);
        }
        // Ohne Datenbank ist nichts bereit, dann ließe sich auch nicht nach Aufträgen und Sicherungen fragen.
        Optional<Text> gescheitert = bereit ? Zugriff.alsDienst(auftraege::hinweis) : Optional.empty();
        Optional<Text> sicherung = bereit ? Zugriff.alsDienst(sicherungen::hinweis) : Optional.empty();
        Optional<Text> vonAussen = person.rolle() == Person.Rolle.VERWALTER ? sperre.hinweis() : Optional.empty();
        return new Zustand(
                bereit,
                Stream.of(
                                vonAussen,
                                zugaenge.hinweis(),
                                dateiablage.hinweis(),
                                bestand.hinweis(),
                                eingang.hinweis(),
                                ausgang.hinweis(),
                                llm.hinweis(),
                                eingebautesModell.hinweis(),
                                ersatzmodell.hinweis(),
                                sicherung,
                                gescheitert)
                        .flatMap(Optional::stream)
                        .toList(),
                ersatzmodell.aktiv().orElse(null));
    }
}
