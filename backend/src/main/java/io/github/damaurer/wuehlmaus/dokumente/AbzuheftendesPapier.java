package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.neuigkeiten.Neuigkeitenquelle;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Dokumente, um die sich die Person kümmert und deren Papier noch niemand abgeheftet hat. Es gibt dafür keine Frist und keine
 * stille Annahme, deshalb erinnert die App immer wieder daran.
 */
@Component
@Order(5)
class AbzuheftendesPapier implements Neuigkeitenquelle {

    /** Kommt nichts dazu, erinnert die App frühestens nach dieser Zeit noch einmal. */
    static final Duration ERINNERUNG = Duration.ofDays(7);

    private final Abheften abheften;
    private final Clock uhr;

    AbzuheftendesPapier(Abheften abheften, Clock uhr) {
        this.abheften = abheften;
        this.uhr = uhr;
    }

    @Override
    public String art() {
        return "abzuheften";
    }

    /** Neu ist, wessen Ordner in der App jetzt feststeht. Gezählt wird alles, was die Liste zeigt. */
    @Override
    public Optional<Meldung> meldung(UUID ich, Instant seit) {
        Instant jetzt = uhr.instant();
        Abheften.Offen offen = abheften.offen(ich, Vorfilter.FUER_MICH, seit, jetzt);
        return offen.anzahl() == 0 || !offen.neu() && seit.plus(ERINNERUNG).isAfter(jetzt)
                ? Optional.empty()
                : Optional.of(new Meldung(
                        Text.von("neuigkeit.abzuheften", "anzahl", offen.anzahl()), "/eingang/abheften", jetzt));
    }
}
