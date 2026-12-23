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
        return authentication(Absicherung.anmeldungVon(new Angemeldet(UUID.randomUUID(), rolle, false)));
    }
}
