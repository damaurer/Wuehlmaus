package io.github.damaurer.wuehlmaus.ablage;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.regex.Pattern;

/** SHA-256 eines Dateiinhalts, hexadezimal und kleingeschrieben. */
public record Pruefsumme(String sha256) {

    private static final Pattern FORM = Pattern.compile("[0-9a-f]{64}");

    public Pruefsumme {
        if (!FORM.matcher(sha256).matches()) {
            throw new IllegalArgumentException("Keine Prüfsumme nach SHA-256");
        }
    }

    /** Liest bis zum Ende und gibt alles an das Ziel weiter. Schließt keinen der beiden. */
    public static Pruefsumme uebertrage(InputStream inhalt, OutputStream ziel) throws IOException {
        MessageDigest rechner;
        try {
            rechner = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        new DigestInputStream(inhalt, rechner).transferTo(ziel);
        return new Pruefsumme(HexFormat.of().formatHex(rechner.digest()));
    }
}
