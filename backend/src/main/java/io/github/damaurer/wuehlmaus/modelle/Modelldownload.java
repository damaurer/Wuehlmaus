package io.github.damaurer.wuehlmaus.modelle;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Lädt die Datei des eingebauten Modells einmal in ihren Speicherbereich.
 *
 * <p>Läuft mit {@link #main} in einem eigenen Container. Nur er hat dafür Internet, und er sieht
 * weder Dokumente noch Datenbank. Kommt ohne Spring und andere Bibliotheken aus.
 */
final class Modelldownload {

    private static final int GEDULD_MILLIS = 60_000;

    /** Unter der Adresse liegt etwas anderes als erwartet. Ein neuer Versuch brächte dasselbe. */
    static final class FalscherInhalt extends IOException {

        private FalscherInhalt() {
            super("Die geladene Datei hat nicht die erwartete Prüfsumme und ist wieder entfernt");
        }
    }

    private final URI quelle;
    private final String sha256;
    private final Path ziel;
    private final Path teil;

    Modelldownload(URI quelle, String sha256, Path ziel) {
        this.quelle = quelle;
        this.sha256 = sha256;
        this.ziel = ziel;
        teil = ziel.resolveSibling(ziel.getFileName() + ".teil");
    }

    /** Angaben: Adresse, Prüfsumme und Zieldatei. Nach einem Fehler versucht es der Container später noch einmal. */
    public static void main(String[] angaben) {
        try {
            new Modelldownload(URI.create(angaben[0]), angaben[1], Path.of(angaben[2])).lade();
            System.out.println("Das eingebaute Modell ist da");
        } catch (FalscherInhalt e) {
            // Endet ohne Fehler, sonst lüde der Container dasselbe immer wieder.
            System.err.println(e.getMessage());
        } catch (IOException e) {
            System.err.println("Das Laden ist unterbrochen und geht bald weiter: " + e);
            System.exit(1);
        }
    }

    /** Setzt einen abgebrochenen Download fort. Unter ihrem Namen erscheint die Datei erst, wenn sie stimmt. */
    void lade() throws IOException {
        if (Files.exists(ziel)) {
            return;
        }
        System.out.println("Das eingebaute Modell wird geladen von " + quelle);
        uebertrage(Files.exists(teil) ? Files.size(teil) : 0);
        if (!sha256.equals(pruefsumme())) {
            Files.delete(teil);
            throw new FalscherInhalt();
        }
        Files.move(teil, ziel, StandardCopyOption.ATOMIC_MOVE);
    }

    private void uebertrage(long vorhanden) throws IOException {
        var verbindung = (HttpURLConnection) quelle.toURL().openConnection();
        verbindung.setConnectTimeout(GEDULD_MILLIS);
        verbindung.setReadTimeout(GEDULD_MILLIS);
        if (vorhanden > 0) {
            verbindung.setRequestProperty("Range", "bytes=" + vorhanden + "-");
        }
        try {
            int status = verbindung.getResponseCode();
            if (status == 416) {
                return; // Es fehlt nichts mehr. Ob alles stimmt, zeigt die Prüfsumme.
            }
            if (status != 200 && status != 206) {
                throw new IOException("Der Server antwortet mit " + status);
            }
            // Bei 200 schickt der Server alles, auch wenn nur der Rest gefragt war.
            StandardOpenOption art = status == 206 ? StandardOpenOption.APPEND : StandardOpenOption.TRUNCATE_EXISTING;
            try (InputStream ein = verbindung.getInputStream();
                    OutputStream aus =
                            Files.newOutputStream(teil, StandardOpenOption.CREATE, StandardOpenOption.WRITE, art)) {
                ein.transferTo(aus);
            }
        } finally {
            verbindung.disconnect();
        }
    }

    private String pruefsumme() throws IOException {
        try (var ein = new DigestInputStream(Files.newInputStream(teil), MessageDigest.getInstance("SHA-256"))) {
            ein.transferTo(OutputStream.nullOutputStream());
            return HexFormat.of().formatHex(ein.getMessageDigest().digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
