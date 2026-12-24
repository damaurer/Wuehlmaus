package io.github.damaurer.wuehlmaus.sicherung;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/** Was ein Programm von PostgreSQL auf seiner Fehlerausgabe meldet. */
final class Fehlerausgabe {

    private static final int HOECHSTENS = 2_000;

    private Fehlerausgabe() {}

    /** Liest bis zum Ende, sonst bliebe das Programm stehen, und behält nur den Anfang. */
    static String lies(InputStream fehler) {
        try (fehler) {
            String anfang = new String(fehler.readNBytes(HOECHSTENS), StandardCharsets.UTF_8).strip();
            fehler.transferTo(OutputStream.nullOutputStream());
            return anfang;
        } catch (IOException e) {
            return "";
        }
    }
}
