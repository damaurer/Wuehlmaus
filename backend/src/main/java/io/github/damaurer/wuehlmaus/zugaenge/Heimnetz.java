package io.github.damaurer.wuehlmaus.zugaenge;

import java.net.InetAddress;
import java.util.Locale;
import java.util.Optional;

/** Was zum Heimnetz zählt. */
final class Heimnetz {

    private Heimnetz() {}

    static boolean privat(InetAddress adresse) {
        return adresse.isLoopbackAddress()
                || adresse.isSiteLocalAddress()
                || adresse.isLinkLocalAddress()
                // fc00::/7, die privaten Adressen von IPv6
                || (adresse.getAddress().length == 16 && (adresse.getAddress()[0] & 0xfe) == 0xfc);
    }

    /** Leer, wenn es ein Name ist. Fragt nie im Netz nach. IPv6 geht mit und ohne eckige Klammern. */
    static Optional<InetAddress> alsIp(String rechner) {
        try {
            return Optional.of(InetAddress.ofLiteral(rechner.replaceFirst("^\\[(.*)]$", "$1")));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /** Dieselbe Schreibweise für denselben Rechner, damit sich Ziele vergleichen lassen. */
    static String einheitlich(String rechner) {
        return alsIp(rechner)
                .map(InetAddress::getHostAddress)
                .orElseGet(() -> rechner.toLowerCase(Locale.ROOT).replaceFirst("\\.$", ""));
    }
}
