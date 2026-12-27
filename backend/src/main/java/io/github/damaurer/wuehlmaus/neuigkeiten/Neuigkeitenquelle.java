package io.github.damaurer.wuehlmaus.neuigkeiten;

import io.github.damaurer.wuehlmaus.api.Text;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Ein Bereich, aus dem es beim Öffnen der App etwas zu sagen gibt. Jede Bean dieses Typs bekommt von selbst eine
 * eigene Zeile. Mit {@code @Order} steht sie weiter oben oder unten.
 */
public interface Neuigkeitenquelle {

    /**
     * @param text ein Satz mit der Anzahl, ohne Titel oder andere Inhalte
     * @param adresse in der App, dort steht genau das, was der Satz zählt
     * @param bis was bis dahin geschah, ist darin enthalten. Hat die Person sie gesehen, geht es beim nächsten Mal
     *     hier weiter
     */
    record Meldung(Text text, String adresse, Instant bis) {}

    /** Unter diesem Namen steht in der Datenbank, bis wohin die Person alles kennt. Er bleibt deshalb gleich. */
    String art();

    /**
     * Zählt nur, was die Person sehen darf. Läuft in {@code Zugriff.alsPerson}.
     *
     * @param seit bis hierhin kennt sie alles
     * @return leer, wenn es nichts Neues gibt
     */
    Optional<Meldung> meldung(UUID ich, Instant seit);
}
