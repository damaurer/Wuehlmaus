package io.github.damaurer.wuehlmaus.sicherung;

import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PushbackInputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.InvalidAlgorithmParameterException;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.HexFormat;
import javax.crypto.Cipher;
import javax.crypto.KDF;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.HKDFParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Verschlüsselt alles, was in die Sicherung kommt.
 *
 * <p>Jede Datei beginnt mit {@link #KENNUNG} und 32 zufälligen Byte. Daraus und aus dem Schlüssel entsteht der
 * eigene Schlüssel dieser Datei. Danach folgen Stücke zu 64 KiB, jedes mit AES-256-GCM verschlüsselt und mit
 * eigenem Prüfwert. Ihre Nonce enthält die laufende Nummer und ob es das letzte ist. So fällt auf, wenn etwas
 * verändert, vertauscht oder abgeschnitten wurde.
 */
final class Chiffre {

    private static final byte[] KENNUNG = "WMSICH1\n".getBytes(StandardCharsets.US_ASCII);
    private static final int SALZ = 32;
    private static final int STUECK = 64 * 1024;
    private static final int PRUEFWERT = 16;

    private final SecureRandom zufall = new SecureRandom();
    private final SecretKey schluessel;
    private final SecretKey fuerNamen;
    private final String gruppe;

    Chiffre(SecretKey schluessel) {
        this.schluessel = schluessel;
        this.fuerNamen = leiteAb("namen", new byte[0], 32, "HmacSHA256");
        this.gruppe = HexFormat.of()
                .formatHex(leiteAb("gruppe", new byte[0], 8, "Generic").getEncoded());
    }

    /** Gleich für alles mit demselben Schlüssel, verrät aber nichts über ihn. */
    String gruppe() {
        return gruppe;
    }

    /** Ohne den Schlüssel lässt sich damit nicht einmal prüfen, ob eine bekannte Datei in der Sicherung ist. */
    String verschleiere(String sha256) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(fuerNamen);
            return HexFormat.of().formatHex(mac.doFinal(sha256.getBytes(StandardCharsets.US_ASCII)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** @param zweck beim Lesen muss er gleich sein. So lässt sich keine Datei als eine andere ausgeben */
    Schreiber verschluessele(OutputStream ziel, String zweck) throws IOException {
        byte[] salz = new byte[SALZ];
        zufall.nextBytes(salz);
        ziel.write(KENNUNG);
        ziel.write(salz);
        return new Schreiber(ziel, leiteAb(zweck, salz, 32, "AES"));
    }

    /** Wirft beim Lesen {@link IOException}, wenn der Schlüssel nicht passt oder etwas verändert ist. */
    InputStream entschluessele(InputStream quelle, String zweck) throws IOException {
        DataInputStream anfang = new DataInputStream(quelle);
        byte[] kennung = new byte[KENNUNG.length];
        byte[] salz = new byte[SALZ];
        try {
            anfang.readFully(kennung);
            anfang.readFully(salz);
        } catch (EOFException e) {
            throw new IOException("Die Datei ist unvollständig", e);
        }
        if (!Arrays.equals(kennung, KENNUNG)) {
            throw new IOException("Das ist keine Datei aus einer Sicherung");
        }
        return new Leser(quelle, leiteAb(zweck, salz, 32, "AES"));
    }

    private SecretKey leiteAb(String zweck, byte[] salz, int laenge, String art) {
        try {
            byte[] wert = KDF.getInstance("HKDF-SHA256")
                    .deriveData(HKDFParameterSpec.ofExtract()
                            .addIKM(schluessel)
                            .addSalt(salz)
                            .thenExpand(zweck.getBytes(StandardCharsets.UTF_8), laenge));
            return new SecretKeySpec(wert, art);
        } catch (NoSuchAlgorithmException | InvalidAlgorithmParameterException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Cipher chiffre(int richtung, SecretKey schluessel, int nummer, boolean letztes) {
        byte[] nonce = ByteBuffer.allocate(12)
                .putInt(7, nummer)
                .put(11, (byte) (letztes ? 1 : 0))
                .array();
        try {
            Cipher chiffre = Cipher.getInstance("AES/GCM/NoPadding");
            chiffre.init(richtung, schluessel, new GCMParameterSpec(PRUEFWERT * 8, nonce));
            return chiffre;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Vollständig ist die Datei erst nach {@link #vollende}. Schließt das Ziel nicht. */
    static final class Schreiber extends OutputStream {

        private final OutputStream ziel;
        private final SecretKey schluessel;
        private final byte[] stueck = new byte[STUECK];
        private int gefuellt;
        private int nummer;

        private Schreiber(OutputStream ziel, SecretKey schluessel) {
            this.ziel = ziel;
            this.schluessel = schluessel;
        }

        @Override
        public void write(int wert) throws IOException {
            write(new byte[] {(byte) wert}, 0, 1);
        }

        @Override
        public void write(byte[] daten, int ab, int laenge) throws IOException {
            int rest = laenge;
            while (rest > 0) {
                if (gefuellt == STUECK) {
                    gibAus(false);
                }
                int teil = Math.min(rest, STUECK - gefuellt);
                System.arraycopy(daten, ab + laenge - rest, stueck, gefuellt, teil);
                gefuellt += teil;
                rest -= teil;
            }
        }

        void vollende() throws IOException {
            gibAus(true);
        }

        private void gibAus(boolean letztes) throws IOException {
            try {
                ziel.write(chiffre(Cipher.ENCRYPT_MODE, schluessel, nummer, letztes)
                        .doFinal(stueck, 0, gefuellt));
            } catch (GeneralSecurityException e) {
                throw new IllegalStateException(e);
            }
            nummer = Math.incrementExact(nummer);
            gefuellt = 0;
        }
    }

    private static final class Leser extends InputStream {

        private final PushbackInputStream quelle;
        private final SecretKey schluessel;
        private byte[] stueck = new byte[0];
        private int gelesen;
        private int nummer;
        private boolean letztes;

        private Leser(InputStream quelle, SecretKey schluessel) {
            this.quelle = new PushbackInputStream(quelle);
            this.schluessel = schluessel;
        }

        @Override
        public int read() throws IOException {
            byte[] eines = new byte[1];
            return read(eines, 0, 1) < 0 ? -1 : eines[0] & 0xff;
        }

        @Override
        public int read(byte[] ziel, int ab, int laenge) throws IOException {
            if (laenge == 0) {
                return 0;
            }
            while (gelesen == stueck.length) {
                if (letztes) {
                    return -1;
                }
                holeStueck();
            }
            int teil = Math.min(laenge, stueck.length - gelesen);
            System.arraycopy(stueck, gelesen, ziel, ab, teil);
            gelesen += teil;
            return teil;
        }

        private void holeStueck() throws IOException {
            byte[] geheim = quelle.readNBytes(STUECK + PRUEFWERT);
            int naechstes = quelle.read();
            if (naechstes >= 0) {
                quelle.unread(naechstes);
            }
            letztes = naechstes < 0;
            try {
                stueck = chiffre(Cipher.DECRYPT_MODE, schluessel, nummer, letztes)
                        .doFinal(geheim);
            } catch (GeneralSecurityException e) {
                throw new IOException("Die Datei ist verändert oder unvollständig, oder der Schlüssel passt nicht", e);
            }
            nummer = Math.incrementExact(nummer);
            gelesen = 0;
        }

        @Override
        public void close() throws IOException {
            quelle.close();
        }
    }
}
