package io.github.damaurer.wuehlmaus.formulare;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.formulare.OffeneFormulare.OffenesFormular;
import io.github.damaurer.wuehlmaus.neuigkeiten.Neuigkeitenquelle;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Vorausgefüllte Formulare, die eine Person noch nicht kennt. An nahe Fristen erinnern {@link DringendeFormulare}. */
@Component
@Order(2)
class NeueFormulare implements Neuigkeitenquelle {

    private final OffeneFormulare formulare;
    private final Clock uhr;

    NeueFormulare(OffeneFormulare formulare, Clock uhr) {
        this.formulare = formulare;
        this.uhr = uhr;
    }

    @Override
    public String art() {
        return "formular";
    }

    @Override
    public Optional<Meldung> meldung(UUID ich, Instant seit) {
        Instant jetzt = uhr.instant();
        List<OffenesFormular> neue = formulare.neue(ich, seit).stream()
                .filter(formular -> !DringendeFormulare.istDringend(formular, uhr))
                .toList();
        return neue.isEmpty()
                ? Optional.empty()
                : Optional.of(new Meldung(Text.von("neuigkeit.formular", "anzahl", neue.size()), adresse(neue), jetzt));
    }

    /** Zu einem einzigen gleich selbst, sonst zur Liste. */
    static String adresse(List<OffenesFormular> formulare) {
        return formulare.size() == 1
                ? "/dokumente/" + formulare.getFirst().dokument().nummer() + "/formular"
                : "/ueberblick/formulare";
    }
}
