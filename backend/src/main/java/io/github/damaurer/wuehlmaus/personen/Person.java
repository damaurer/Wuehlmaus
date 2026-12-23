package io.github.damaurer.wuehlmaus.personen;

import java.util.UUID;
import org.springframework.data.annotation.Id;

/** Die Id vergibt die Datenbank, bei neuen Personen ist sie {@code null}. */
public record Person(@Id UUID id, String anmeldename, String name, String passwortHash, Rolle rolle, boolean aktiv) {

    public enum Rolle {
        VERWALTER,
        NUTZER
    }
}
