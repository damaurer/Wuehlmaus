package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.ablage.Pruefsumme;
import io.github.damaurer.wuehlmaus.dokumente.Dateibewegungen.Bewegung;
import java.io.IOException;

/** Die Datei ist verschoben, aber jemand hat dabei noch in sie geschrieben. */
public class DateiGeaendert extends IOException {

    private final transient Bewegung bewegung;
    private final transient Pruefsumme jetzt;

    DateiGeaendert(Bewegung bewegung, Pruefsumme jetzt) {
        super("Die Datei hat sich beim Verschieben geändert");
        this.bewegung = bewegung;
        this.jetzt = jetzt;
    }

    public Bewegung bewegung() {
        return bewegung;
    }

    public Pruefsumme jetzt() {
        return jetzt;
    }
}
