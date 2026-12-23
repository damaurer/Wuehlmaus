package io.github.damaurer.wuehlmaus.betrieb;

import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.boot.health.contributor.Status;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Zustand für die Startseite. Alles unter /actuator leitet nginx nicht weiter. */
@RestController
class ZustandController {

    record Zustand(boolean bereit) {}

    private final HealthEndpoint gesundheit;

    ZustandController(HealthEndpoint gesundheit) {
        this.gesundheit = gesundheit;
    }

    @GetMapping("/zustand")
    Zustand zustand() {
        return new Zustand(Status.UP.equals(gesundheit.health().getStatus()));
    }
}
