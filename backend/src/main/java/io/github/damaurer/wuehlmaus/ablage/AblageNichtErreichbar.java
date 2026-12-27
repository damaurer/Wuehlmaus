package io.github.damaurer.wuehlmaus.ablage;

import java.io.IOException;

/** Die Ablage fehlt gerade als Ganzes. Über einzelne Dateien sagt das nichts aus. */
public class AblageNichtErreichbar extends IOException {

    public AblageNichtErreichbar(String meldung) {
        super(meldung);
    }
}
