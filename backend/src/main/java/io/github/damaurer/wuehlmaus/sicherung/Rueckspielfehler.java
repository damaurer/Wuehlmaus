package io.github.damaurer.wuehlmaus.sicherung;

/** Das Zurückspielen geht so nicht. Die Meldung ist für die Person am Gerät und sagt, was zu tun ist. */
class Rueckspielfehler extends Exception {

    Rueckspielfehler(String meldung) {
        super(meldung);
    }

    Rueckspielfehler(String meldung, Throwable ursache) {
        super(meldung, ursache);
    }
}
