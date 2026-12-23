package io.github.damaurer.wuehlmaus.zugaenge;

import java.util.Objects;

/**
 * Ein Passwort oder Schlüssel im Klartext, nur für den Weg zum fremden Dienst.
 *
 * <p>Bewusst kein Record: So steht der Wert weder in {@code toString} noch in einer API-Antwort,
 * auch nicht, wenn ein Geheimnis versehentlich in einem anderen Objekt steckt.
 */
public final class Geheimnis {

    private final String wert;

    public Geheimnis(String wert) {
        this.wert = Objects.requireNonNull(wert);
    }

    public String klartext() {
        return wert;
    }

    @Override
    public String toString() {
        return "(Geheimnis)";
    }
}
