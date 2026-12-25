package io.github.damaurer.wuehlmaus.ablage;

import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFileAttributeView;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Ablage in einem Ordner, den das Betriebssystem bereitstellt: auf der Festplatte, in einem
 * Docker-Volume oder auf einer eingehängten Netzwerkfreigabe.
 *
 * <p>Im obersten Ordner liegt eine Datei mit dem Kennzeichen dieser Ablage. Fehlt sie, ist vermutlich
 * die Freigabe nicht eingehängt und der Ordner nur deshalb leer. Dann gilt die Ablage als nicht
 * erreichbar, damit niemand die Dateien für gelöscht hält oder am falschen Ort neue anlegt.
 */
final class OrdnerAblage extends Ordnerleser implements Ablage {

    static final String KENNZEICHEN = Ablagepfad.EIGENE + "ablage";

    private static final Logger LOG = LoggerFactory.getLogger(OrdnerAblage.class);
    private static final String TEIL = ".teil";
    private static final Duration TEIL_AUFGEGEBEN = Duration.ofDays(1);

    private final UUID kennung;
    private final boolean mitVerweisen;
    private final String kennzeichen;

    OrdnerAblage(Path wurzel, UUID kennung) {
        this(wurzel, kennung, true);
    }

    /** Ohne Verweise (Hardlinks) verhält sie sich wie auf einem Dateisystem, das keine kennt. */
    OrdnerAblage(Path wurzel, UUID kennung, boolean mitVerweisen) {
        this(wurzel, kennung, mitVerweisen, KENNZEICHEN);
    }

    /** @param kennzeichen Name der Datei, an der sich dieser Ordner erkennen lässt */
    OrdnerAblage(Path wurzel, UUID kennung, boolean mitVerweisen, String kennzeichen) {
        super(wurzel);
        this.kennung = kennung;
        this.mitVerweisen = mitVerweisen;
        this.kennzeichen = kennzeichen;
    }

    static Optional<String> liesKennzeichen(Path wurzel) throws IOException {
        return liesKennzeichen(wurzel, KENNZEICHEN);
    }

    static Optional<String> liesKennzeichen(Path wurzel, String name) throws IOException {
        try {
            return Optional.of(Files.readString(wurzel.resolve(name), StandardCharsets.ISO_8859_1)
                    .strip());
        } catch (NoSuchFileException e) {
            return Optional.empty();
        }
    }

    /** Nur, wenn es noch keines gibt. */
    static void schreibeKennzeichen(Path wurzel, UUID kennung) throws IOException {
        Files.writeString(wurzel.resolve(KENNZEICHEN), kennung + "\n", StandardOpenOption.CREATE);
    }

    @Override
    void pruefeErreichbar() throws AblageNichtErreichbar {
        boolean passt;
        try {
            passt = liesKennzeichen(wurzel, kennzeichen).equals(Optional.of(kennung.toString()));
        } catch (IOException e) {
            throw new AblageNichtErreichbar("Die Dateiablage lässt sich nicht lesen.");
        }
        if (!passt) {
            throw new AblageNichtErreichbar("Im Ordner fehlt das Kennzeichen dieser Installation.");
        }
    }

    @Override
    public Pruefsumme schreibe(Ablagepfad ziel, InputStream inhalt) throws IOException {
        return erreichbar(() -> {
            Path pfad = findeZiel(ziel);
            if (Files.exists(pfad, LinkOption.NOFOLLOW_LINKS)) {
                throw new FileAlreadyExistsException(ziel.wert());
            }
            raeumeTeileAuf(pfad.getParent());
            Path teil = pfad.resolveSibling(Ablagepfad.EIGENE + UUID.randomUUID() + TEIL);
            try {
                Pruefsumme summe;
                try (FileChannel kanal =
                        FileChannel.open(teil, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                    summe = Pruefsumme.uebertrage(inhalt, Channels.newOutputStream(kanal));
                    kanal.force(true);
                }
                verlege(teil, pfad);
                sichere(pfad.getParent());
                return summe;
            } finally {
                Files.deleteIfExists(teil);
            }
        });
    }

    /**
     * Holt eine Datei aus einem anderen Ordner als Kopie, samt Zeitpunkt der letzten Änderung und, wo es das
     * gibt, den Rechten. Unter ihrem Namen erscheint sie erst, wenn sie vollständig ist und genau diesen Inhalt
     * hat.
     *
     * @throws InhaltGeaendert wenn die Quelle etwas anderes enthält. Dann entsteht nichts
     */
    void kopiereAus(OrdnerAblage andere, Ablagepfad von, Ablagepfad nach, Pruefsumme inhalt) throws IOException {
        Path quelle = andere.findeDatei(von);
        Path ziel = findeZiel(nach);
        if (Files.exists(ziel, LinkOption.NOFOLLOW_LINKS)) {
            throw new FileAlreadyExistsException(nach.wert());
        }
        raeumeTeileAuf(ziel.getParent());
        Path teil = ziel.resolveSibling(Ablagepfad.EIGENE + UUID.randomUUID() + TEIL);
        try {
            try (InputStream strom = Files.newInputStream(quelle, LinkOption.NOFOLLOW_LINKS);
                    FileChannel kanal =
                            FileChannel.open(teil, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                if (!Pruefsumme.uebertrage(strom, Channels.newOutputStream(kanal))
                        .equals(inhalt)) {
                    throw new InhaltGeaendert(von);
                }
                kanal.force(true);
            }
            uebertrageMerkmale(quelle, teil);
            verlege(teil, ziel);
            sichere(ziel.getParent());
        } finally {
            Files.deleteIfExists(teil);
        }
    }

    boolean gibtEs(Ablagepfad datei) throws IOException {
        return Files.isRegularFile(finde(datei), LinkOption.NOFOLLOW_LINKS);
    }

    /** Nur aufzurufen, wenn der Inhalt nachweislich noch woanders liegt oder für immer weg soll. */
    void entferne(Ablagepfad datei) throws IOException {
        Path pfad = findeDatei(datei);
        Files.delete(pfad);
        sichere(pfad.getParent());
    }

    /** Nicht jeder Speicher kann das. Dann bekommt die Kopie, was er vorgibt. */
    private static void uebertrageMerkmale(Path quelle, Path ziel) {
        try {
            PosixFileAttributeView rechte =
                    Files.getFileAttributeView(quelle, PosixFileAttributeView.class, LinkOption.NOFOLLOW_LINKS);
            if (rechte != null) {
                Files.setPosixFilePermissions(ziel, rechte.readAttributes().permissions());
            }
        } catch (IOException | UnsupportedOperationException e) {
            LOG.debug("Die Rechte einer Datei lassen sich nicht übernehmen");
        }
        try {
            // Zuletzt, damit nichts danach den Zeitpunkt wieder ändert
            Files.setLastModifiedTime(ziel, Files.getLastModifiedTime(quelle, LinkOption.NOFOLLOW_LINKS));
        } catch (IOException e) {
            LOG.debug("Der Zeitpunkt der letzten Änderung lässt sich nicht übernehmen");
        }
    }

    @Override
    public void verschiebe(Ablagepfad von, Ablagepfad nach) throws IOException {
        erreichbar(() -> {
            Path quelle = findeDatei(von);
            Path ziel = findeZiel(nach);
            try {
                verlege(quelle, ziel);
            } catch (FileAlreadyExistsException e) {
                if (!Files.isSameFile(quelle, ziel)) {
                    throw e;
                }
                vollende(quelle, ziel);
            } catch (AtomicMoveNotSupportedException e) {
                kopiere(von, nach);
            }
            sichere(ziel.getParent());
            return null;
        });
    }

    @Override
    public void vollende(Ablagepfad von, Ablagepfad nach, Pruefsumme inhalt) throws IOException {
        erreichbar(() -> {
            Path quelle = finde(von);
            Path ziel = findeZiel(nach);
            boolean quelleDa = Files.isRegularFile(quelle, LinkOption.NOFOLLOW_LINKS);
            boolean zielDa = Files.isRegularFile(ziel, LinkOption.NOFOLLOW_LINKS);
            if (quelleDa && zielDa && !Files.isSameFile(quelle, ziel)) {
                if (Files.size(ziel) == 0) {
                    Files.delete(ziel); // der Platzhalter
                } else if (pruefsumme(nach).equals(inhalt)) {
                    // Die Kopie ist vollständig. Hat die Quelle inzwischen anderen Inhalt, ist sie eine neue Datei.
                    if (pruefsumme(von).equals(inhalt)) {
                        Files.delete(quelle);
                    }
                    return null;
                }
            }
            if (quelleDa || !zielDa) {
                verschiebe(von, nach);
            }
            return null;
        });
    }

    @Override
    public void loesche(Ablagepfad datei) throws IOException {
        erreichbar(() -> {
            try {
                entferne(datei);
            } catch (NoSuchFileException e) {
                // Ein früherer Versuch war schon so weit.
            }
            return null;
        });
    }

    @Override
    public void legeOrdnerAn(Ablagepfad ordner) throws IOException {
        erreichbar(() -> Files.createDirectories(finde(ordner)));
    }

    private Path findeZiel(Ablagepfad ziel) throws IOException {
        if (ziel.istWurzel()) {
            throw new IllegalArgumentException("Das Ziel braucht einen Namen");
        }
        Path pfad = finde(ziel);
        Files.createDirectories(pfad.getParent());
        return pfad;
    }

    /**
     * Gibt der Datei einen neuen Namen, ohne je etwas zu ersetzen. {@code Files.move} genügt dafür
     * nicht: Es sieht erst nach und benennt dann um, dazwischen kann das Ziel entstehen. Ein
     * zusätzlicher Verweis auf die Datei entsteht dagegen nur, wenn der Name frei ist.
     */
    private void verlege(Path quelle, Path ziel) throws IOException {
        if (mitVerweisen) {
            boolean gelungen = false;
            try {
                Files.createLink(ziel, quelle);
                gelungen = true;
            } catch (FileAlreadyExistsException | NoSuchFileException e) {
                throw e;
            } catch (FileSystemException | UnsupportedOperationException e) {
                // Dieses Dateisystem kennt keine Verweise, oder das Ziel liegt auf einem anderen.
            }
            if (gelungen) {
                Files.delete(quelle);
                return;
            }
        }
        verlegeMitPlatzhalter(quelle, ziel);
    }

    /**
     * Eine leere Datei belegt den Namen, und nur sie wird ersetzt. Nach einem Absturz genau dazwischen
     * bleibt sie liegen, die Quelle ist dann unberührt.
     */
    private static void verlegeMitPlatzhalter(Path quelle, Path ziel) throws IOException {
        Files.createFile(ziel);
        try {
            Files.move(quelle, ziel, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            // Im Netz kann das Umbenennen gelungen sein, obwohl ein Fehler zurückkommt.
            if (Files.exists(quelle) && Files.size(ziel) == 0) {
                Files.delete(ziel);
            }
            throw e;
        }
    }

    /**
     * Beide Pfade führen zur selben Datei. Entweder ist ein früheres Verschieben abgebrochen, bevor der
     * alte Name weg war, oder das Dateisystem unterscheidet Groß- und Kleinschreibung nicht. Im
     * zweiten Fall gibt es nur einen Namen, und Löschen träfe die einzige Datei.
     */
    private void vollende(Path quelle, Path ziel) throws IOException {
        if (!Files.isSameFile(quelle.getParent(), ziel.getParent())) {
            Files.delete(quelle);
            return;
        }
        String alt = quelle.getFileName().toString();
        String neu = ziel.getFileName().toString();
        if (alt.equals(neu)) {
            return;
        }
        boolean altDa = false;
        boolean neuDa = false;
        try (DirectoryStream<Path> inhalt = Files.newDirectoryStream(quelle.getParent())) {
            for (Path kind : inhalt) {
                String name = kind.getFileName().toString();
                altDa |= name.equals(alt);
                neuDa |= name.equals(neu);
            }
        } catch (DirectoryIteratorException e) {
            throw e.getCause();
        }
        if (altDa && neuDa) {
            Files.delete(quelle);
        } else {
            aendereSchreibweise(quelle, ziel);
        }
    }

    /**
     * Direkt umzubenennen bliebe ohne Wirkung und ohne Fehler: Linux hält beide Namen für dieselbe Datei.
     * Der Zwischenname ist absichtlich sichtbar, damit die Datei auch nach einem Absturz genau hier
     * beim Auflisten auftaucht.
     */
    private void aendereSchreibweise(Path quelle, Path ziel) throws IOException {
        Path zwischen = quelle.resolveSibling("Umbenennung-" + UUID.randomUUID());
        // Über den neuen Namen, sonst hält ihn der Zwischenspeicher einer Freigabe noch kurz für belegt.
        verlege(ziel, zwischen);
        try {
            verlege(zwischen, ziel);
        } catch (IOException e) {
            try {
                verlege(zwischen, quelle);
            } catch (IOException zurueck) {
                e.addSuppressed(zurueck);
            }
            throw e;
        }
    }

    /** Für Unterordner, die auf einem anderen Datenträger liegen. Die Quelle geht erst nach der Prüfung. */
    private void kopiere(Ablagepfad von, Ablagepfad nach) throws IOException {
        Pruefsumme summe;
        try (InputStream inhalt = lies(von)) {
            summe = schreibe(nach, inhalt);
        }
        if (!pruefsumme(nach).equals(summe) || !pruefsumme(von).equals(summe)) {
            throw new FileSystemException(
                    von.wert(), nach.wert(), "Die Kopie stimmt nicht überein, die Quelle bleibt stehen");
        }
        Files.delete(finde(von));
    }

    /** Teile bleiben nur nach einem Absturz liegen und sind immer Kopien. */
    private static void raeumeTeileAuf(Path ordner) throws IOException {
        Instant grenze = Instant.now().minus(TEIL_AUFGEGEBEN);
        try (DirectoryStream<Path> teile = Files.newDirectoryStream(ordner, Ablagepfad.EIGENE + "*" + TEIL)) {
            for (Path teil : teile) {
                if (Files.getLastModifiedTime(teil).toInstant().isBefore(grenze)) {
                    Files.deleteIfExists(teil);
                }
            }
        } catch (NoSuchFileException e) {
            // Ein anderer Vorgang war schneller.
        } catch (DirectoryIteratorException e) {
            throw e.getCause();
        }
    }

    /** Damit der neue Name einen Stromausfall übersteht. Nicht jedes Dateisystem kann das. */
    private static void sichere(Path ordner) {
        try (FileChannel kanal = FileChannel.open(ordner, StandardOpenOption.READ)) {
            kanal.force(true);
        } catch (IOException e) {
            LOG.debug("Der Ordner lässt sich nicht ausdrücklich sichern");
        }
    }
}
