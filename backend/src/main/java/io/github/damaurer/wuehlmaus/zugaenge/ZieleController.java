package io.github.damaurer.wuehlmaus.zugaenge;

import io.github.damaurer.wuehlmaus.api.Text;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Wohin Daten das Heimnetz verlassen. Dass das nur der Verwalter sieht, prüft {@link Ausgang}. */
@RestController
class ZieleController {

    record Aussenziel(Text zweck, String adresse, Text inhalt) {}

    private final Ausgang ausgang;

    ZieleController(Ausgang ausgang) {
        this.ausgang = ausgang;
    }

    @GetMapping("/ziele/ausserhalb")
    List<Aussenziel> ausserhalb() {
        return ausgang.ausserhalb().stream()
                .map(ziel -> new Aussenziel(ziel.zweck(), adresse(ziel), ziel.inhalt()))
                .toList();
    }

    private static String adresse(Ziel ziel) {
        String rechner = ziel.rechner().contains(":") ? "[" + ziel.rechner() + "]" : ziel.rechner();
        return rechner + ":" + ziel.port();
    }
}
