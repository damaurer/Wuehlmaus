package io.github.damaurer.wuehlmaus.sicherung;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.neuigkeiten.Neuigkeitenquelle;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Sagt dem Verwalter beim Öffnen der App, dass die eingerichtete Sicherung ausbleibt. In die Einstellungen sieht sonst
 * niemand von selbst.
 */
@Component
@Order(0)
class AusgebliebeneSicherung implements Neuigkeitenquelle {

    private final Sicherungen sicherungen;
    private final JdbcClient jdbc;

    AusgebliebeneSicherung(Sicherungen sicherungen, JdbcClient jdbc) {
        this.sicherungen = sicherungen;
        this.jdbc = jdbc;
    }

    @Override
    public String art() {
        return "sicherung";
    }

    @Override
    public Optional<Meldung> meldung(UUID ich, Instant seit) {
        boolean verwalter = jdbc.sql("select exists (select from person where id = ? and rolle = 'verwalter')")
                .param(ich)
                .query(Boolean.class)
                .single();
        if (!verwalter) {
            return Optional.empty();
        }
        return Zugriff.alsDienst(sicherungen::warnung)
                .filter(warnung -> warnung.seit().isAfter(seit))
                .map(warnung -> new Meldung(Text.von("neuigkeit.sicherung"), "/einstellungen", warnung.seit()));
    }
}
