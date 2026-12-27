package io.github.damaurer.wuehlmaus.personen;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.zugaenge.Ziel;
import io.github.damaurer.wuehlmaus.zugaenge.Zielquelle;
import java.util.List;
import java.util.Optional;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/** Gibt den Weg zum Anmeldedienst frei. Ohne HTTPS geht es nur im Heimnetz. */
@Component
class Anbieterziel implements Zielquelle {

    private final Environment umgebung;

    Anbieterziel(Environment umgebung) {
        this.umgebung = umgebung;
    }

    @Override
    public List<Ziel> ziele() {
        return Optional.ofNullable(Anbietereinstellung.lies(umgebung).einstellung()).stream()
                .map(angaben -> Ziel.fuer(
                        angaben.adresse(),
                        Text.von("ziel.anbieter"),
                        Text.von("ziel.anbieterInhalt"),
                        "https".equals(angaben.adresse().getScheme())))
                .toList();
    }
}
