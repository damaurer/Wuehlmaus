package io.github.damaurer.wuehlmaus.ablage;

import java.io.IOException;

/** Die Datei enthält etwas anderes als erwartet. Sie ist geblieben, wo sie war. */
public class InhaltGeaendert extends IOException {

    InhaltGeaendert(Ablagepfad datei) {
        super("Die Datei hat inzwischen einen anderen Inhalt: " + datei);
    }
}
