package io.github.damaurer.wuehlmaus.einrichtung;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.einrichtung.Einrichtungsschritt.Art;
import io.github.damaurer.wuehlmaus.einrichtung.Einrichtungsstand.Ergebnis;
import io.github.damaurer.wuehlmaus.einrichtung.Einrichtungsstand.Stand;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;

/** Die Schritte der Einrichtung. Wechselt selbst zu {@code Zugriff.alsDienst}. */
@Component
class Einrichtung {

    private static final String NUR_VERWALTER = "hasRole('VERWALTER')";

    /** @param laeuft bis zum Abschluss führt die Oberfläche den Verwalter von selbst hierher */
    record Fortschritt(boolean laeuft, List<Schrittstand> schritte) {}

    /**
     * @param erledigt sonst ist der Schritt ein offener Punkt
     * @param bearbeitet ob der Verwalter ihn schon bestätigt oder übersprungen hat
     */
    record Schrittstand(Art art, boolean erledigt, boolean bearbeitet) {}

    private final Einrichtungsstand stand;
    private final Map<Art, Einrichtungsschritt> schritte;

    Einrichtung(Einrichtungsstand stand, List<Einrichtungsschritt> schritte) {
        this.stand = stand;
        this.schritte = schritte.stream()
                .collect(Collectors.toMap(
                        Einrichtungsschritt::art,
                        Function.identity(),
                        (einer, anderer) -> {
                            throw new IllegalStateException("Zweimal derselbe Schritt: " + einer.art());
                        },
                        () -> new EnumMap<>(Art.class)));
        if (this.schritte.size() != Art.values().length) {
            throw new IllegalStateException("Nicht jeder Schritt der Einrichtung hat eine Bean.");
        }
    }

    @PreAuthorize(NUR_VERWALTER)
    Fortschritt fortschritt() {
        return Zugriff.alsDienst(() -> {
            Stand bisher = stand.lies();
            return new Fortschritt(
                    bisher.laeuft(),
                    Arrays.stream(Art.values())
                            .map(art -> new Schrittstand(
                                    art,
                                    bisher.schritte().get(art) == Ergebnis.ERLEDIGT
                                            || schritte.get(art).erledigt(),
                                    bisher.schritte().containsKey(art)))
                            .toList());
        });
    }

    /** Lehnt mit 409 ab, solange dafür noch etwas fehlt. */
    @PreAuthorize(NUR_VERWALTER)
    void bestaetige(Art art) {
        Einrichtungsschritt schritt = schritte.get(art);
        Zugriff.alsDienst(() -> {
            if (!schritt.ohneEinstellung() && !schritt.erledigt()) {
                throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("einrichtung.fehler.nochOffen"));
            }
            stand.merke(art, Ergebnis.ERLEDIGT);
            return null;
        });
    }

    /** Der Schritt bleibt ein offener Punkt. */
    @PreAuthorize(NUR_VERWALTER)
    void ueberspringe(Art art) {
        Zugriff.alsDienst(() -> {
            stand.merke(art, Ergebnis.UEBERSPRUNGEN);
            return null;
        });
    }

    /** Geht auch mit offenen Punkten. */
    @PreAuthorize(NUR_VERWALTER)
    void schliesseAb() {
        Zugriff.alsDienst(() -> {
            stand.schliesseAb();
            return null;
        });
    }
}
