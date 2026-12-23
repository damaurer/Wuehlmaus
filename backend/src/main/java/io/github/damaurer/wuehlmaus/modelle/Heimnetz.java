package io.github.damaurer.wuehlmaus.modelle;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Arrays;

/** Erkennt, ob ein Rechner im Heimnetz steht. Im Zweifel nicht, dann fragt die Oberfläche nach. */
final class Heimnetz {

    enum Lage {
        HEIMNETZ,
        AUSSERHALB,
        /** Der Name lässt sich nicht auflösen. */
        UNBEKANNT
    }

    private Heimnetz() {}

    static Lage lage(URI adresse) {
        return lage(adresse.getHost());
    }

    static Lage lage(String rechner) {
        try {
            return Arrays.stream(InetAddress.getAllByName(rechner)).allMatch(Heimnetz::privat)
                    ? Lage.HEIMNETZ
                    : Lage.AUSSERHALB;
        } catch (UnknownHostException e) {
            return Lage.UNBEKANNT;
        }
    }

    /** Zeigt auf das Gerät selbst, im Betrieb also in den Container des Backends. */
    static boolean selbst(URI adresse) {
        try {
            return InetAddress.getByName(adresse.getHost()).isLoopbackAddress();
        } catch (UnknownHostException e) {
            return false;
        }
    }

    private static boolean privat(InetAddress adresse) {
        return adresse.isLoopbackAddress()
                || adresse.isSiteLocalAddress()
                || adresse.isLinkLocalAddress()
                // fc00::/7, die privaten Adressen von IPv6
                || (adresse.getAddress().length == 16 && (adresse.getAddress()[0] & 0xfe) == 0xfc);
    }
}
