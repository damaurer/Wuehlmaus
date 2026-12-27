package io.github.damaurer.wuehlmaus.formulare;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.formulare.OffeneFormulare.OffenesFormular;
import io.github.damaurer.wuehlmaus.neuigkeiten.Neuigkeitenquelle;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Formulare, die bald zurückmüssen. Sie stehen ganz oben, und an jedes erinnert die App noch einmal. */
@Component
@Order(0)
class DringendeFormulare implements Neuigkeitenquelle {

    private static final int TAGE_VORHER = 7;

    /** Wie in den Dokumenten. */
    private static final DateTimeFormatter TAG = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    private final OffeneFormulare formulare;
    private final Clock uhr;

    DringendeFormulare(OffeneFormulare formulare, Clock uhr) {
        this.formulare = formulare;
        this.uhr = uhr;
    }

    static boolean istDringend(OffenesFormular formular, Clock uhr) {
        return formular.frist() != null
                && !formular.frist().isAfter(LocalDate.now(uhr).plusDays(TAGE_VORHER));
    }

    @Override
    public String art() {
        return "formularfrist";
    }

    /** Neu ist, was seitdem dringend wurde oder erst seitdem ausgefüllt ist. */
    @Override
    public Optional<Meldung> meldung(UUID ich, Instant seit) {
        Instant jetzt = uhr.instant();
        LocalDate schonGemeldetBis = LocalDate.ofInstant(seit, uhr.getZone()).plusDays(TAGE_VORHER);
        Set<UUID> neue = formulare.neue(ich, seit).stream()
                .map(OffenesFormular::dokument)
                .map(Dokument::id)
                .collect(Collectors.toSet());
        List<OffenesFormular> dringende = formulare.liste(ich, Vorfilter.FUER_MICH).stream()
                .filter(formular -> istDringend(formular, uhr))
                .filter(formular -> formular.frist().isAfter(schonGemeldetBis)
                        || neue.contains(formular.dokument().id()))
                .toList();
        return dringende.isEmpty()
                ? Optional.empty()
                : Optional.of(new Meldung(
                        Text.von(
                                "neuigkeit.formularfrist",
                                "anzahl",
                                dringende.size(),
                                "tag",
                                TAG.format(dringende.getFirst().frist())),
                        NeueFormulare.adresse(dringende),
                        jetzt));
    }
}
