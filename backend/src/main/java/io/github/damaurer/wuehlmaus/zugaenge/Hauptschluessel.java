package io.github.damaurer.wuehlmaus.zugaenge;

import io.github.damaurer.wuehlmaus.api.Text;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.KDF;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.HKDFParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Die Schlüssel aus der Schlüsseldatei, eine Zeile {@code Version:Base64} je Schlüssel.
 *
 * <p>Verschlüsselt wird mit der höchsten Version. Ältere Zeilen braucht es nur, bis alles darauf
 * umgestellt ist.
 */
final class Hauptschluessel {

    /** Die Datei ist nicht zu gebrauchen. Der Text ist für die Oberfläche und enthält keine Werte aus ihr. */
    static final class Unbrauchbar extends Exception {

        private final Text text;
        private final boolean fehlt;
        private final boolean verweigert;

        private Unbrauchbar(Text text, boolean fehlt, boolean verweigert) {
            super(text.schluessel());
            this.text = text;
            this.fehlt = fehlt;
            this.verweigert = verweigert;
        }

        Text text() {
            return text;
        }

        boolean fehlt() {
            return fehlt;
        }

        /** Dem Backend fehlen die Leserechte. */
        boolean verweigert() {
            return verweigert;
        }
    }

    record Verschluesselt(byte[] geheimnis, byte[] nonce, int schluesselVersion) {}

    private static final Pattern ZEILE = Pattern.compile("([1-9][0-9]{0,8}):([A-Za-z0-9+/]{43}=)");
    private static final String VERFAHREN = "AES/GCM/NoPadding";
    private static final int NONCE_BYTES = 12;
    private static final int PRUEFWERT_BITS = 128;

    private final SecureRandom zufall = new SecureRandom();
    private final TreeMap<Integer, SecretKey> schluessel;

    private Hauptschluessel(TreeMap<Integer, SecretKey> schluessel) {
        this.schluessel = schluessel;
    }

    static Hauptschluessel lies(Path datei) throws Unbrauchbar {
        List<String> zeilen;
        try {
            zeilen = Files.readAllLines(datei, StandardCharsets.ISO_8859_1);
        } catch (NoSuchFileException e) {
            throw new Unbrauchbar(Text.von("zugang.hauptschluesselFehlt"), true, false);
        } catch (IOException e) {
            throw new Unbrauchbar(
                    Text.von("zugang.hauptschluesselNichtLesbar"), false, e instanceof AccessDeniedException);
        }
        TreeMap<Integer, SecretKey> schluessel = new TreeMap<>();
        for (int i = 0; i < zeilen.size(); i++) {
            String zeile = zeilen.get(i).strip();
            if (zeile.isEmpty()) {
                continue;
            }
            Matcher teile = ZEILE.matcher(zeile);
            if (!teile.matches()
                    || schluessel.putIfAbsent(Integer.valueOf(teile.group(1)), ausBase64(teile.group(2))) != null) {
                throw new Unbrauchbar(Text.von("zugang.hauptschluesselUngueltig", "zeile", i + 1), false, false);
            }
        }
        if (schluessel.isEmpty()) {
            throw new Unbrauchbar(Text.von("zugang.hauptschluesselLeer"), false, false);
        }
        return new Hauptschluessel(schluessel);
    }

    private static SecretKey ausBase64(String text) {
        return new SecretKeySpec(Base64.getDecoder().decode(text), "AES");
    }

    int aktuelleVersion() {
        return schluessel.lastKey();
    }

    /** Ein eigener Schlüssel je Zweck. Aus ihm lässt sich der Hauptschlüssel nicht zurückrechnen. */
    SecretKey ableitung(String zweck) {
        return ableitung(schluessel.lastEntry().getValue(), zweck);
    }

    /** Je Version eine, die neueste zuerst. */
    List<SecretKey> ableitungen(String zweck) {
        return schluessel.descendingMap().values().stream()
                .map(version -> ableitung(version, zweck))
                .toList();
    }

    private static SecretKey ableitung(SecretKey version, String zweck) {
        try {
            return KDF.getInstance("HKDF-SHA256")
                    .deriveKey(
                            "Generic",
                            HKDFParameterSpec.ofExtract()
                                    .addIKM(version)
                                    .thenExpand(zweck.getBytes(StandardCharsets.UTF_8), 32));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    Verschluesselt verschluessele(UUID zugang, Geheimnis geheimnis) {
        byte[] nonce = new byte[NONCE_BYTES];
        zufall.nextBytes(nonce);
        try {
            byte[] verschluesselt = chiffre(Cipher.ENCRYPT_MODE, zugang, nonce, aktuelleVersion())
                    .doFinal(geheimnis.klartext().getBytes(StandardCharsets.UTF_8));
            return new Verschluesselt(verschluesselt, nonce, aktuelleVersion());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    boolean passtZu(UUID zugang, Verschluesselt wert) {
        try {
            entschluessele(zugang, wert);
            return true;
        } catch (AEADBadTagException e) {
            return false;
        }
    }

    /**
     * @throws AEADBadTagException wenn der Schlüssel fehlt oder ein anderer ist, oder wenn die Zeile
     *     verändert oder vertauscht wurde
     */
    Geheimnis entschluessele(UUID zugang, Verschluesselt wert) throws AEADBadTagException {
        if (!schluessel.containsKey(wert.schluesselVersion())) {
            throw new AEADBadTagException("Schlüssel %d fehlt".formatted(wert.schluesselVersion()));
        }
        try {
            byte[] klartext = chiffre(Cipher.DECRYPT_MODE, zugang, wert.nonce(), wert.schluesselVersion())
                    .doFinal(wert.geheimnis());
            return new Geheimnis(new String(klartext, StandardCharsets.UTF_8));
        } catch (AEADBadTagException e) {
            throw e;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private Cipher chiffre(int richtung, UUID zugang, byte[] nonce, int version) throws GeneralSecurityException {
        Cipher chiffre = Cipher.getInstance(VERFAHREN);
        chiffre.init(richtung, schluessel.get(version), new GCMParameterSpec(PRUEFWERT_BITS, nonce));
        // Bindet den Wert an seine Zeile: In einer anderen lässt er sich nicht entschlüsseln.
        chiffre.updateAAD(ByteBuffer.allocate(16)
                .putLong(zugang.getMostSignificantBits())
                .putLong(zugang.getLeastSignificantBits())
                .array());
        return chiffre;
    }
}
