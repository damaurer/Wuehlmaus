package io.github.damaurer.wuehlmaus.auftraege;

import io.github.damaurer.wuehlmaus.api.Text;
import java.time.Duration;
import java.time.LocalTime;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** Entfernt fertige Aufträge nach 30 Tagen. Gescheiterte bleiben stehen, bis sich jemand kümmert. */
@Component
class Aufraeumen implements Auftragsart {

    static final String NAME = "auftraege_aufraeumen";

    private static final Duration AUFBEWAHRUNG = Duration.ofDays(30);

    private final Warteschlange warteschlange;

    Aufraeumen(Warteschlange warteschlange) {
        this.warteschlange = warteschlange;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Text bezeichnung() {
        return Text.von("auftrag.art.auftraegeAufraeumen");
    }

    @Override
    public Optional<LocalTime> taeglichUm() {
        return Optional.of(LocalTime.of(3, 30));
    }

    @Override
    public Abschluss fuehreAus(Auftrag auftrag) {
        return () -> warteschlange.loescheFertige(AUFBEWAHRUNG);
    }
}
