package io.github.damaurer.wuehlmaus.fakten;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.fakten.Fristen.Frist;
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

/**
 * Was heute oder morgen ansteht, jeden Tag wieder, bis es erledigt ist. Dazu einmal, was seit dem letzten Mal vorbeiging
 * und noch offen ist. Eine Woche vorher erinnern schon die {@link EndendeFristen}.
 */
@Component
@Order(0)
class FaelligeFristen implements Neuigkeitenquelle {

    private final Fristen fristen;
    private final Clock uhr;

    FaelligeFristen(Fristen fristen, Clock uhr) {
        this.fristen = fristen;
        this.uhr = uhr;
    }

    @Override
    public String art() {
        return "frist_faellig";
    }

    @Override
    public Optional<Meldung> meldung(UUID ich, Instant seit) {
        Instant jetzt = uhr.instant();
        LocalDate heute = LocalDate.now(uhr);
        LocalDate zuletzt = LocalDate.ofInstant(seit, uhr.getZone());
        List<Frist> faellige = fristen.faellige(ich, Vorfilter.FUER_MICH);
        // Heute schon gesehen: Dann zählt nur, was danach dazukam.
        Set<UUID> neue = zuletzt.isBefore(heute) ? Set.of() : fristen.neueAngaben(ich, faellige, seit);
        List<Frist> offen = faellige.stream()
                .filter(frist -> zuletzt.isBefore(heute)
                        ? frist.tage() >= 0 || !frist.tag().isBefore(zuletzt)
                        : neue.contains(frist.angabe().id()))
                .toList();
        return offen.isEmpty()
                ? Optional.empty()
                : Optional.of(new Meldung(
                        Text.von(
                                "neuigkeit.faellig",
                                "heute",
                                offen.stream()
                                        .filter(frist -> frist.tage() == 0)
                                        .count(),
                                "morgen",
                                offen.stream()
                                        .filter(frist -> frist.tage() == 1)
                                        .count(),
                                "vorbei",
                                offen.stream().filter(frist -> frist.tage() < 0).count()),
                        "/ueberblick/fristen?wer=verantwortlich",
                        jetzt));
    }
}
