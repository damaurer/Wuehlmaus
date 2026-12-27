package io.github.damaurer.wuehlmaus.sicherung;

import io.github.damaurer.wuehlmaus.api.Text;

/** Die Sicherung geht gerade nicht. Der Grund ist für die Oberfläche und enthält keine Inhalte. */
class SicherungGescheitert extends Exception {

    private final Text grund;

    SicherungGescheitert(Text grund) {
        super(grund.schluessel());
        this.grund = grund;
    }

    SicherungGescheitert(Text grund, Throwable ursache) {
        super(grund.schluessel(), ursache);
        this.grund = grund;
    }

    Text grund() {
        return grund;
    }
}
