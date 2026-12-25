package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart;
import java.time.LocalTime;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Entfernt endgültig, was vor mehr als 30 Tagen gelöscht wurde. Bisher sind das nur Notizen. */
@Component
class Papierkorb implements Auftragsart {

    static final String NAME = "geloeschtes_entfernen";

    private final JdbcClient jdbc;

    Papierkorb(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Optional<LocalTime> taeglichUm() {
        return Optional.of(LocalTime.of(3, 40));
    }

    @Override
    public Abschluss fuehreAus(Auftrag auftrag) {
        return () ->
                jdbc.sql("select entferne_geloeschte()").query(Integer.class).single();
    }
}
