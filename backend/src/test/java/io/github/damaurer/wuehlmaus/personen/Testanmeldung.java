package io.github.damaurer.wuehlmaus.personen;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;

import java.util.UUID;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** Für Tests anderer Module: Anfragen einer angemeldeten Person, ohne dass es ihr Konto geben muss. */
public final class Testanmeldung {

    private Testanmeldung() {}

    public static RequestPostProcessor angemeldet() {
        return angemeldet(Person.Rolle.NUTZER);
    }

    public static RequestPostProcessor angemeldet(Person.Rolle rolle) {
        return angemeldet(UUID.randomUUID(), rolle);
    }

    /** Für Vorgänge, die ins Protokoll kommen: Dafür muss es das Konto geben. */
    public static RequestPostProcessor angemeldet(UUID id, Person.Rolle rolle) {
        return authentication(Absicherung.anmeldungVon(new Angemeldet(id, rolle, false)));
    }
}
