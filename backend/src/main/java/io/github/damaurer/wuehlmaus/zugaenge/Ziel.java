package io.github.damaurer.wuehlmaus.zugaenge;

import io.github.damaurer.wuehlmaus.api.Text;
import java.net.URI;

/**
 * Ein Rechner samt Port, zu dem das Backend Verbindungen aufbauen darf.
 *
 * @param zweck wofür es eingestellt ist, für die Oberfläche
 * @param inhalt was dorthin fließt, als Satz für die Oberfläche
 * @param ausserhalbErlaubt der Verwalter hat bestätigt, dass es außerhalb des Heimnetzes liegen darf
 */
public record Ziel(String rechner, int port, Text zweck, Text inhalt, boolean ausserhalbErlaubt) {

    public Ziel {
        rechner = Heimnetz.einheitlich(rechner);
        if (!rechner.matches("\\S+") || port < 1 || port > 65535) {
            throw new IllegalArgumentException("Kein brauchbares Ziel");
        }
    }

    /** @param adresse beginnt mit http oder https */
    public static Ziel fuer(URI adresse, Text zweck, Text inhalt, boolean ausserhalbErlaubt) {
        int port = adresse.getPort() != -1
                ? adresse.getPort()
                : adresse.getScheme().equals("https") ? 443 : 80;
        return new Ziel(adresse.getHost(), port, zweck, inhalt, ausserhalbErlaubt);
    }
}
