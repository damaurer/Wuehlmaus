package io.github.damaurer.wuehlmaus.fakten;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.fakten.Fristen.Frist;
import io.github.damaurer.wuehlmaus.fakten.Fristen.Fristart;
import io.github.damaurer.wuehlmaus.neuigkeiten.Neuigkeitenquelle;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Fristen, die bald enden, aus Dokumenten, um die sich die Person kümmert. An jede erinnert die App einmal. */
@Component
@Order(1)
class EndendeFristen implements Neuigkeitenquelle {

    static final int TAGE_VORHER = 7;

    private final Fristen fristen;
    private final Clock uhr;

    EndendeFristen(Fristen fristen, Clock uhr) {
        this.fristen = fristen;
        this.uhr = uhr;
    }

    @Override
    public String art() {
        return "frist";
    }

    /** Neu ist auch, was erst seitdem gelesen wurde oder worum sich die Person erst seitdem kümmert. */
    @Override
    public Optional<Meldung> meldung(UUID ich, Instant seit) {
        Instant jetzt = uhr.instant();
        // Für heute und morgen sind die FaelligeFristen da.
        List<Frist> bald = fristen.bald(ich, Vorfilter.FUER_MICH, TAGE_VORHER).stream()
                .filter(frist -> frist.tage() > 1)
                .toList();
        LocalDate schonGemeldetBis = LocalDate.ofInstant(seit, uhr.getZone()).plusDays(TAGE_VORHER);
        List<Frist> frueher = bald.stream()
                .filter(frist -> !frist.tag().isAfter(schonGemeldetBis))
                .toList();
        Set<UUID> neue = fristen.neueAngaben(ich, frueher, seit);
        List<Frist> gemeldet = bald.stream()
                .filter(frist ->
                        !frueher.contains(frist) || neue.contains(frist.angabe().id()))
                .toList();
        long termine = gemeldet.stream()
                .filter(frist -> frist.art() == Fristart.TERMIN)
                .count();
        long anzahl = gemeldet.size() - termine;
        return gemeldet.isEmpty()
                ? Optional.empty()
                : Optional.of(new Meldung(
                        Text.von("neuigkeit.frist", "anzahl", anzahl, "termine", termine, "tage", TAGE_VORHER),
                        "/ueberblick?wer=verantwortlich",
                        jetzt));
    }
}
