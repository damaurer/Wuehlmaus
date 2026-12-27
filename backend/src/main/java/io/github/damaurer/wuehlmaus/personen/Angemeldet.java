package io.github.damaurer.wuehlmaus.personen;

import java.security.Principal;
import java.util.UUID;

/** Die angemeldete Person einer Anfrage. Controller bekommen sie mit {@code @AuthenticationPrincipal}. */
public record Angemeldet(UUID id, Person.Rolle rolle, boolean passwortVorlaeufig) implements Principal {

    /** Erscheint in Meldungen von Spring Security, deshalb die Id und nicht der Name. */
    @Override
    public String getName() {
        return id.toString();
    }
}
