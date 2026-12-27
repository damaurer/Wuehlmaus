package io.github.damaurer.wuehlmaus.sicherung;

import io.github.damaurer.wuehlmaus.einrichtung.Einrichtungsschritt;
import org.springframework.stereotype.Component;

/** Ob die letzte Sicherung gelungen ist, zählt hier nicht. Dafür gibt es {@link Sicherungen#hinweis()}. */
@Component
class SicherungEinrichten implements Einrichtungsschritt {

    private final Sicherungen sicherungen;

    SicherungEinrichten(Sicherungen sicherungen) {
        this.sicherungen = sicherungen;
    }

    @Override
    public Art art() {
        return Art.SICHERUNG;
    }

    @Override
    public boolean erledigt() {
        return sicherungen.eingerichtet().isPresent();
    }
}
