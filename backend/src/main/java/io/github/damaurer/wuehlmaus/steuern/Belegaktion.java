package io.github.damaurer.wuehlmaus.steuern;

import io.github.damaurer.wuehlmaus.aktionen.Aktionsart;
import io.github.damaurer.wuehlmaus.aktionen.Plan;
import io.github.damaurer.wuehlmaus.aktionen.Vorschau;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.steuern.Belegwuensche.Belegstand;
import io.github.damaurer.wuehlmaus.steuern.Belegwuensche.Wunsch;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Nimmt einen Beleg aus dem Chat in die Steuermappe auf oder heraus. */
@Component
public class Belegaktion implements Aktionsart<Belegaktion.Angaben> {

    record Angaben(UUID dokument, Belegstand alt, Belegstand neu) {}

    private final Belegwuensche wuensche;
    private final Steuermappen mappen;
    private final Dokumente dokumente;

    Belegaktion(Belegwuensche wuensche, Steuermappen mappen, Dokumente dokumente) {
        this.wuensche = wuensche;
        this.mappen = mappen;
        this.dokumente = dokumente;
    }

    /** Lehnt ab, wenn sich nicht sagen lässt, für welches Jahr es wäre. */
    public Plan<?> plane(Dokument dokument, boolean aufnehmen) {
        Belegstand alt = wuensche.stand(dokument.id());
        Belegstand neu = mappen.neuerStand(
                        dokument.id(),
                        aufnehmen ? Wunsch.AUFNEHMEN : Wunsch.AUSSCHLIESSEN,
                        alt.thema(),
                        alt.jahr(),
                        alt.betrag())
                .apply(alt);
        return new Plan<>(
                this,
                new Angaben(dokument.id(), alt, neu),
                new Vorschau(
                        aufnehmen ? Text.von("aktion.steuer.aufnehmen") : Text.von("aktion.steuer.ausschliessen"),
                        List.of(new Vorschau.Aenderung(
                                Text.von("allgemein.wortlaut", "text", dokument.titel()),
                                null,
                                aufnehmen
                                        ? Text.von(
                                                "aktion.steuer.drin",
                                                "jahr",
                                                String.valueOf(mappen.jahr(dokument.id(), neu)))
                                        : Text.von("aktion.steuer.draussen")))),
                Set.of(dokument.id()));
    }

    @Override
    public String name() {
        return "steuerbeleg";
    }

    @Override
    public Class<Angaben> angaben() {
        return Angaben.class;
    }

    @Override
    public void fuehreAus(UUID ich, Angaben angaben) {
        pruefeSicht(ich, angaben.dokument());
        wuensche.aendere(ich, angaben.dokument(), wechsel(angaben.alt(), angaben.neu()));
    }

    @Override
    public void nimmZurueck(UUID ich, Angaben angaben) {
        pruefeSicht(ich, angaben.dokument());
        wuensche.nimmZurueck(
                ich, angaben.dokument(), angaben.alt(), angaben.neu(), wechsel(angaben.neu(), angaben.alt()));
    }

    private void pruefeSicht(UUID ich, UUID dokument) {
        if (dokumente.finde(ich, List.of(dokument)).isEmpty()) {
            throw new NichtGefunden();
        }
    }

    private static UnaryOperator<Belegstand> wechsel(Belegstand von, Belegstand nach) {
        return bisher -> {
            if (!bisher.equals(von)) {
                throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("steuer.fehler.inzwischenGeaendert"));
            }
            return nach;
        };
    }
}
