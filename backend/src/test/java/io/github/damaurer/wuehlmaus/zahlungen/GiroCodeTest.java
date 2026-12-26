package io.github.damaurer.wuehlmaus.zahlungen;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.ResultMetadataType;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import java.util.Arrays;
import java.util.Map;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Liest jeden Code so zurück, wie es eine Banking-App tut: als Bild. */
class GiroCodeTest {

    private static final String IBAN = "DE02120300000000202051";

    @Test
    void enthaeltDieAngabenInDerVorgeschriebenenReihenfolge() throws Exception {
        assertThat(lies(new Zahlungsdaten("Müller & Söhne", IBAN, "1234.50", "Rechnung 47/11")))
                .isEqualTo("BCD\n002\n1\nSCT\n\nMüller & Söhne\n" + IBAN + "\nEUR1234.50\n\n\nRechnung 47/11");
        assertThat(lies(new Zahlungsdaten("A", IBAN, "0.01", "")))
                .isEqualTo("BCD\n002\n1\nSCT\n\nA\n" + IBAN + "\nEUR0.01");
    }

    @Test
    void auchDerLaengsteBleibtInDerErlaubtenGroesse() throws Exception {
        Zahlungsdaten laengste = new Zahlungsdaten("N".repeat(70), IBAN, "999999999.99", "z".repeat(140));
        assertThat(lies(laengste)).endsWith("\n" + "z".repeat(140));
        // Version 13 hat 69 Felder, dazu der Rand.
        assertThat(GiroCode.aus(laengste).orElseThrow().seite()).isLessThanOrEqualTo(69 + 8);
        assertThat(GiroCode.aus(new Zahlungsdaten("ü".repeat(70), IBAN, "1.00", "ü".repeat(140))))
                .isEmpty();
    }

    /** Außerhalb des EWR muss die BIC dabei sein. */
    @ParameterizedTest
    @ValueSource(strings = {"CH9300762011623852957", "GB29NWBK60161331926819"})
    void ohneBicGibtEsDortKeinen(String iban) {
        assertThat(GiroCode.aus(new Zahlungsdaten("A", iban, "1.00", ""))).isEmpty();
    }

    static String lies(Zahlungsdaten daten) throws Exception {
        return lies(GiroCode.aus(daten).orElseThrow());
    }

    static String lies(GiroCode code) throws Exception {
        int feld = 4;
        int seite = code.seite() * feld;
        int[] bild = new int[seite * seite];
        Arrays.fill(bild, 0xFFFFFF);
        for (MatchResult teil : Pattern.compile("M(\\d+) (\\d+)h(\\d+)v1h-\\d+z")
                .matcher(code.pfad())
                .results()
                .toList()) {
            int von = Integer.parseInt(teil.group(1)) * feld;
            int bis = von + Integer.parseInt(teil.group(3)) * feld;
            int oben = Integer.parseInt(teil.group(2)) * feld;
            for (int y = oben; y < oben + feld; y++) {
                Arrays.fill(bild, y * seite + von, y * seite + bis, 0);
            }
        }
        Result ergebnis = new QRCodeReader()
                .decode(
                        new BinaryBitmap(new HybridBinarizer(new RGBLuminanceSource(seite, seite, bild))),
                        Map.of(DecodeHintType.CHARACTER_SET, "UTF-8"));
        assertThat(ergebnis.getResultMetadata()).containsEntry(ResultMetadataType.ERROR_CORRECTION_LEVEL, "M");
        // Keine Kennung für einen Zeichensatz, die steht nicht in EPC069-12.
        assertThat(ergebnis.getResultMetadata()).containsEntry(ResultMetadataType.SYMBOLOGY_IDENTIFIER, "]Q1");
        return ergebnis.getText();
    }
}
