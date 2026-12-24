package io.github.damaurer.wuehlmaus.personen;

import java.security.SecureRandom;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** Was ein Befehl am Gerät einmal anzeigt und jemand im Browser abtippt. */
final class Zufallsgeheimnis {

    private static final SecureRandom ZUFALL = new SecureRandom();
    /** Ohne Zeichen, die sich beim Abtippen verwechseln lassen. */
    private static final String ZEICHEN = "abcdefghjkmnpqrstuvwxyz23456789";

    private Zufallsgeheimnis() {}

    /** Vier Gruppen zu vier Zeichen, das sind knapp 80 Bit. */
    static String neu() {
        return IntStream.range(0, 4)
                .mapToObj(gruppe -> ZUFALL.ints(4, 0, ZEICHEN.length())
                        .mapToObj(i -> String.valueOf(ZEICHEN.charAt(i)))
                        .collect(Collectors.joining()))
                .collect(Collectors.joining("-"));
    }
}
