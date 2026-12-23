package io.github.damaurer.wuehlmaus.betrieb;

import io.github.damaurer.wuehlmaus.zugaenge.Zugaenge;
import java.util.List;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.boot.health.contributor.Status;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Zustand für die Startseite. Alles unter /actuator leitet nginx nicht weiter. */
@RestController
class ZustandController {

    /** Hinweise nennen, was eingeschränkt ist, obwohl die Anwendung läuft. */
    record Zustand(boolean bereit, List<String> hinweise) {}

    private final HealthEndpoint gesundheit;
    private final Zugaenge zugaenge;

    ZustandController(HealthEndpoint gesundheit, Zugaenge zugaenge) {
        this.gesundheit = gesundheit;
        this.zugaenge = zugaenge;
    }

    @GetMapping("/zustand")
    Zustand zustand() {
        return new Zustand(
                Status.UP.equals(gesundheit.health().getStatus()),
                zugaenge.hinweis().stream().toList());
    }
}
