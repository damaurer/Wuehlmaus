package io.github.damaurer.wuehlmaus.zahlungen;

import com.google.zxing.WriterException;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.google.zxing.qrcode.encoder.ByteMatrix;
import com.google.zxing.qrcode.encoder.Encoder;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.Set;

/**
 * Ein QR-Code, aus dem Banking-Apps eine Überweisung ausfüllen. Aufbau und Grenzen legt der European Payments Council in
 * EPC069-12 fest, hier Fassung 002.
 *
 * @param seite so viele Felder ist er breit und hoch, samt dem Rand
 * @param pfad die dunklen Felder als Pfad in SVG, ein Feld ist eine Einheit
 */
record GiroCode(int seite, String pfad) {

    static final int NAME_HOECHSTENS = 70;
    static final int ZWECK_HOECHSTENS = 140;

    /** Mehr passt nicht in den größten erlaubten Code. */
    private static final int BYTES_HOECHSTENS = 331;

    /** Heller Rand, den Lesegeräte brauchen. */
    private static final int RAND = 4;

    /** Länder im Zahlungsraum SEPA, aber nicht im EWR. Dort verlangt die Vorschrift eine BIC, und die kennt die App nicht. */
    private static final Set<String> NUR_MIT_BIC =
            Set.of("AD", "AL", "CH", "GB", "GI", "MC", "MD", "ME", "MK", "RS", "SM", "VA");

    static boolean moeglich(String iban) {
        return !NUR_MIT_BIC.contains(iban.substring(0, 2));
    }

    /** Leer, wenn die Angaben zu lang sind oder es für das Land keinen gibt. */
    static Optional<GiroCode> aus(Zahlungsdaten daten) {
        String inhalt = inhalt(daten);
        byte[] bytes = inhalt.getBytes(StandardCharsets.UTF_8);
        if (!moeglich(daten.iban()) || bytes.length > BYTES_HOECHSTENS) {
            return Optional.empty();
        }
        try {
            // So stehen die Bytes unverändert im Code. Mit UTF-8 als Angabe stellte ZXing eine Kennung voran, die in
            // EPC069-12 nicht vorkommt.
            String jeByteEinZeichen = new String(bytes, StandardCharsets.ISO_8859_1);
            return Optional.of(zeichne(
                    Encoder.encode(jeByteEinZeichen, ErrorCorrectionLevel.M).getMatrix()));
        } catch (WriterException e) {
            throw new IllegalArgumentException("Die Zahlung passt in keinen QR-Code", e);
        }
    }

    private static String inhalt(Zahlungsdaten daten) {
        String ohneZweck = String.join(
                "\n",
                "BCD",
                "002",
                "1", // UTF-8
                "SCT",
                "", // BIC
                daten.empfaenger(),
                daten.iban(),
                "EUR" + daten.betrag());
        // Dazwischen fehlen der Schlüssel für die Art der Zahlung und die Referenz nach ISO 11649.
        return daten.zweck().isEmpty() ? ohneZweck : ohneZweck + "\n\n\n" + daten.zweck();
    }

    private static GiroCode zeichne(ByteMatrix felder) {
        StringBuilder pfad = new StringBuilder();
        for (int y = 0; y < felder.getHeight(); y++) {
            for (int x = 0; x < felder.getWidth(); x++) {
                int anfang = x;
                while (x < felder.getWidth() && felder.get(x, y) == 1) {
                    x++;
                }
                if (x > anfang) {
                    int breite = x - anfang;
                    pfad.append('M').append(anfang + RAND).append(' ').append(y + RAND);
                    pfad.append('h')
                            .append(breite)
                            .append("v1h-")
                            .append(breite)
                            .append('z');
                }
            }
        }
        return new GiroCode(felder.getWidth() + 2 * RAND, pfad.toString());
    }
}
