package io.github.damaurer.wuehlmaus.personen;

import java.util.UUID;
import org.springframework.data.annotation.Id;

/**
 * Die Id vergibt die Datenbank, bei neuen Personen ist sie {@code null}.
 *
 * @param passwortVorlaeufig der Verwalter hat das Passwort vergeben, die Person noch kein eigenes festgelegt
 */
public record Person(
        @Id UUID id,
        String anmeldename,
        String name,
        String passwortHash,
        Rolle rolle,
        boolean aktiv,
        boolean passwortVorlaeufig) {

    public enum Rolle {
        VERWALTER,
        NUTZER
    }
}
