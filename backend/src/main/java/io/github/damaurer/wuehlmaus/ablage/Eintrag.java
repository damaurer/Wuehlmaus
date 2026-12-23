package io.github.damaurer.wuehlmaus.ablage;

import java.time.Instant;

/** Was beim Auflisten in einem Ordner steht. */
public sealed interface Eintrag {

    Ablagepfad pfad();

    record Ordner(Ablagepfad pfad) implements Eintrag {}

    /** Ändern sich Größe oder Zeitpunkt, ist der Inhalt vermutlich neu. Sicher sagt es die Prüfsumme.
     * Der Zeitpunkt ist auf Mikrosekunden gekürzt, genauer merkt ihn sich die Datenbank nicht. */
    record Datei(Ablagepfad pfad, long groesse, Instant geaendertAm) implements Eintrag {}
}
