package io.github.damaurer.wuehlmaus.kaeufe;

import io.github.damaurer.wuehlmaus.aktionen.Aktionsart;
import io.github.damaurer.wuehlmaus.aktionen.Plan;
import io.github.damaurer.wuehlmaus.aktionen.Vorschau;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.kaeufe.Kaeufe.Kaufangaben;
import io.github.damaurer.wuehlmaus.kaeufe.Kaufwuensche.Kaufstand;
import io.github.damaurer.wuehlmaus.kaeufe.Kaufwuensche.Wunsch;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Nimmt aus dem Chat einen Kauf auf oder heraus oder trägt sein Garantieende ein. */
@Component
public class Kaufaktion implements Aktionsart<Kaufaktion.Angaben> {

    private static final DateTimeFormatter TAG = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    record Angaben(UUID beleg, Kaufstand alt, Kaufstand neu) {}

    private final Kaufwuensche wuensche;
    private final Dokumente dokumente;

    Kaufaktion(Kaufwuensche wuensche, Dokumente dokumente) {
        this.wuensche = wuensche;
        this.dokumente = dokumente;
    }

    public Plan<?> planeKauf(Dokument beleg, boolean aufnehmen) {
        Kaufstand alt = wuensche.stand(beleg.id());
        return plan(
                beleg,
                alt,
                Kaufstand.von(
                        aufnehmen ? Wunsch.AUFNEHMEN : Wunsch.AUSSCHLIESSEN,
                        alt.name(),
                        alt.gekauftAm(),
                        alt.garantieBis()),
                aufnehmen ? Text.von("aktion.kauf.aufnehmen") : Text.von("aktion.kauf.ausschliessen"),
                null,
                aufnehmen ? Text.von("aktion.kauf.drin") : Text.von("aktion.kauf.draussen"));
    }

    /** Lehnt ab, was nicht sein kann. */
    public Plan<?> planeGarantie(Dokument beleg, LocalDate bis) {
        Kaufstand alt = wuensche.stand(beleg.id());
        return plan(
                beleg,
                alt,
                Kaeufe.neuerStand(Wunsch.AUFNEHMEN, new Kaufangaben(alt.name(), alt.gekauftAm(), bis)),
                Text.von("aktion.kauf.garantie"),
                alt.garantieBis() == null ? null : bis(alt.garantieBis()),
                bis(bis));
    }

    private static Text bis(LocalDate tag) {
        return Text.von("aktion.kauf.garantieBis", "tag", TAG.format(tag));
    }

    private Plan<?> plan(
            Dokument beleg, Kaufstand alt, Kaufstand neu, Text titel, @Nullable Text vorher, Text nachher) {
        return new Plan<>(
                this,
                new Angaben(beleg.id(), alt, neu),
                new Vorschau(
                        titel,
                        List.of(new Vorschau.Aenderung(
                                Text.von("allgemein.wortlaut", "text", beleg.titel()), vorher, nachher))),
                Set.of(beleg.id()));
    }

    @Override
    public String name() {
        return "kauf";
    }

    @Override
    public Class<Angaben> angaben() {
        return Angaben.class;
    }

    @Override
    public void fuehreAus(UUID ich, Angaben angaben) {
        pruefeSicht(ich, angaben.beleg());
        wuensche.aendere(ich, angaben.beleg(), wechsel(angaben.alt(), angaben.neu()));
    }

    @Override
    public void nimmZurueck(UUID ich, Angaben angaben) {
        pruefeSicht(ich, angaben.beleg());
        wuensche.nimmZurueck(ich, angaben.beleg(), angaben.alt(), angaben.neu(), wechsel(angaben.neu(), angaben.alt()));
    }

    private void pruefeSicht(UUID ich, UUID beleg) {
        if (dokumente.finde(ich, List.of(beleg)).isEmpty()) {
            throw new NichtGefunden();
        }
    }

    private static UnaryOperator<Kaufstand> wechsel(Kaufstand von, Kaufstand nach) {
        return bisher -> {
            if (!bisher.equals(von)) {
                throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("kauf.fehler.inzwischenGeaendert"));
            }
            return nach;
        };
    }
}
