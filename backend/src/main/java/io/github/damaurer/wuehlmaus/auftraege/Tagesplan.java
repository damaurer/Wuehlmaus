package io.github.damaurer.wuehlmaus.auftraege;

import java.time.Clock;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Stellt Tagesaufgaben ein, sobald ihre Uhrzeit erreicht ist. */
@Component
class Tagesplan {

    private final Auftragsarten arten;
    private final Auftraege auftraege;
    private final Clock uhr;

    @Autowired
    Tagesplan(Auftragsarten arten, Auftraege auftraege, @Value("${wuehlmaus.zeitzone}") ZoneId zeitzone) {
        this(arten, auftraege, Clock.system(zeitzone));
    }

    Tagesplan(Auftragsarten arten, Auftraege auftraege, Clock uhr) {
        this.arten = arten;
        this.auftraege = auftraege;
        this.uhr = uhr;
    }

    /** Darf beliebig oft laufen: Das Kennzeichen enthält den Tag, deshalb entsteht je Tag nur ein Auftrag. */
    void stelleFaelligeEin() {
        ZonedDateTime jetzt = ZonedDateTime.now(uhr);
        for (Auftragsart art : arten.alle()) {
            art.taeglichUm()
                    .map(uhrzeit -> Tagesaufgabe.kennzeichen(art.name(), uhrzeit, jetzt))
                    .ifPresent(kennzeichen ->
                            auftraege.stelleEin(NeuerAuftrag.fuer(art.name()).nurEinmal(kennzeichen)));
        }
    }
}
