package io.github.damaurer.wuehlmaus.personen;

import io.github.damaurer.wuehlmaus.einrichtung.Einrichtungsschritt;
import org.springframework.stereotype.Component;

/** Erledigt mit dem zweiten Konto. Wer allein lebt, bestätigt das. */
@Component
class PersonenEinrichten implements Einrichtungsschritt {

    private final PersonRepository personen;

    PersonenEinrichten(PersonRepository personen) {
        this.personen = personen;
    }

    @Override
    public Art art() {
        return Art.PERSONEN;
    }

    @Override
    public boolean erledigt() {
        return personen.count() > 1;
    }

    @Override
    public boolean ohneEinstellung() {
        return true;
    }
}
