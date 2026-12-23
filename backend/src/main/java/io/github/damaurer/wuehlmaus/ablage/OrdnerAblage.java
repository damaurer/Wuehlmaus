package io.github.damaurer.wuehlmaus.ablage;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.time.Instant;
import java.util.Iterator;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Ablage in einem Ordner, den das Betriebssystem bereitstellt: auf der Festplatte, in einem
 * Docker-Volume oder auf einer eingehängten Netzwerkfreigabe.
 *
 * <p>Im obersten Ordner liegt eine Datei mit dem Kennzeichen dieser Ablage. Fehlt sie, ist vermutlich
 * die Freigabe nicht eingehängt und der Ordner nur deshalb leer. Dann gilt die Ablage als nicht
 * erreichbar, damit niemand die Dateien für gelöscht hält oder am falschen Ort neue anlegt.
 *
 * <p>Symbolische Verknüpfungen werden nicht verfolgt, sie könnten aus der Ablage hinausführen.
 */
final class OrdnerAblage implements Ablage {

    static final String KENNZEICHEN = Ablagepfad.EIGENE + "ablage";

    private static final Logger LOG = LoggerFactory.getLogger(OrdnerAblage.class);
    private static final String TEIL = ".teil";
    private static final Duration TEIL_AUFGEGEBEN = Duration.ofDays(1);

    @FunctionalInterface
    private interface Vorgang<T> {
        T fuehreAus() throws IOException;
    }

    private final Path wurzel;
    private final UUID kennung;
    private final boolean mitVerweisen;

    OrdnerAblage(Path wurzel, UUID kennung) {
        this(wurzel, kennung, true);
    }

    /** Ohne Verweise (Hardlinks) verhält sie sich wie auf einem Dateisystem, das keine kennt. */
    OrdnerAblage(Path wurzel, UUID kennung, boolean mitVerweisen) {
        this.wurzel = wurzel;
        this.kennung = kennung;
        this.mitVerweisen = mitVerweisen;
    }

    static Optional<String> liesKennzeichen(Path wurzel) throws IOException {
        try {
            return Optional.of(Files.readString(wurzel.resolve(KENNZEICHEN), StandardCharsets.ISO_8859_1)
                    .strip());
        } catch (NoSuchFileException e) {
            return Optional.empty();
        }
    }

    /** Nur, wenn es noch keines gibt. */
    static void schreibeKennzeichen(Path wurzel, UUID kennung) throws IOException {
        Files.writeString(wurzel.resolve(KENNZEICHEN), kennung + "\n", StandardOpenOption.CREATE);
    }

    void pruefeErreichbar() throws AblageNichtErreichbar {
        boolean passt;
        try {
            passt = liesKennzeichen(wurzel).equals(Optional.of(kennung.toString()));
        } catch (IOException e) {
            throw new AblageNichtErreichbar("Die Dateiablage lässt sich nicht lesen.");
        }
        if (!passt) {
            throw new AblageNichtErreichbar("Im Ordner der Dateiablage fehlt das Kennzeichen dieser Installation.");
        }
    }

    @Override
    public Stream<Eintrag> listeAuf(Ablagepfad ordner) throws IOException {
        return erreichbar(() -> {
            Path pfad = finde(ordner);
            if (!Files.isDirectory(pfad, LinkOption.NOFOLLOW_LINKS)) {
                throw Files.exists(pfad, LinkOption.NOFOLLOW_LINKS)
                        ? new NotDirectoryException(ordner.wert())
                        : new NoSuchFileException(ordner.wert());
            }
            DirectoryStream<Path> inhalt = Files.newDirectoryStream(pfad);
            Iterator<Path> kinder = inhalt.iterator();
            return Stream.generate(() -> naechstes(kinder))
                    .takeWhile(Optional::isPresent)
                    .map(Optional::get)
                    .onClose(() -> schliesse(inhalt))
                    .flatMap(kind -> eintrag(ordner, kind).stream());
        });
    }

    @Override
    public InputStream lies(Ablagepfad datei) throws IOException {
        return erreichbar(() -> Files.newInputStream(findeDatei(datei), LinkOption.NOFOLLOW_LINKS));
    }

    @Override
    public Pruefsumme pruefsumme(Ablagepfad datei) throws IOException {
        return erreichbar(() -> {
            try (InputStream inhalt = Files.newInputStream(findeDatei(datei), LinkOption.NOFOLLOW_LINKS)) {
                return Pruefsumme.uebertrage(inhalt, OutputStream.nullOutputStream());
            }
        });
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
    public Optional<Closeable> beobachte(Consumer<Ablagepfad> geaendert) throws IOException {
        return erreichbar(() -> Optional.of(Ordnerbeobachtung.starte(wurzel, geaendert)));
    }

    /**
     * Fehlt eine Datei nur, weil inzwischen die ganze Ablage weg ist, soll das niemand für eine
     * gelöschte Datei halten. Deshalb wird nach einem Fehler noch einmal nachgesehen.
     */
    private <T> T erreichbar(Vorgang<T> vorgang) throws IOException {
        pruefeErreichbar();
        try {
            return vorgang.fuehreAus();
        } catch (IOException e) {
            pruefeErreichbar();
            throw e;
        }
    }

    private Path finde(Ablagepfad gesucht) throws IOException {
        Path pfad = wurzel;
        for (String teil : gesucht.teile()) {
            Path naechster;
            try {
                naechster = pfad.resolve(teil);
            } catch (InvalidPathException e) {
                throw new IllegalArgumentException("Diesen Namen kennt das Dateisystem nicht", e);
            }
            // Unter Windows trennt auch der umgekehrte Schrägstrich Ordner voneinander.
            if (!naechster.getFileName().toString().equals(teil)
                    || naechster.getNameCount() != pfad.getNameCount() + 1) {
                throw new IllegalArgumentException("Diesen Namen kennt das Dateisystem nicht");
            }
            if (Files.isSymbolicLink(naechster)) {
                throw new FileSystemException(gesucht.wert(), null, "Verknüpfungen werden nicht verfolgt");
            }
            pfad = naechster;
        }
        return pfad;
    }

    private Path findeDatei(Ablagepfad gesucht) throws IOException {
        Path pfad = finde(gesucht);
        if (!Files.isRegularFile(pfad, LinkOption.NOFOLLOW_LINKS)) {
            throw new NoSuchFileException(gesucht.wert());
        }
        return pfad;
    }

    private Path findeZiel(Ablagepfad ziel) throws IOException {
        if (ziel.istWurzel()) {
            throw new IllegalArgumentException("Das Ziel braucht einen Namen");
        }
        Path pfad = finde(ziel);
        Files.createDirectories(pfad.getParent());
        return pfad;
    }

    private static Optional<Path> naechstes(Iterator<Path> kinder) {
        try {
            return kinder.hasNext() ? Optional.of(kinder.next()) : Optional.empty();
        } catch (DirectoryIteratorException e) {
            throw new UncheckedIOException(e.getCause());
        }
    }

    private static Optional<Eintrag> eintrag(Ablagepfad ordner, Path pfad) {
        String name = pfad.getFileName().toString();
        if (name.startsWith(Ablagepfad.EIGENE)) {
            return Optional.empty();
        }
        if (!pfad.resolveSibling(name).equals(pfad)) {
            LOG.warn("In der Ablage liegt etwas, dessen Name nicht in UTF-8 gespeichert ist. Es wird übergangen.");
            return Optional.empty();
        }
        BasicFileAttributes angaben;
        try {
            angaben = Files.readAttributes(pfad, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException e) {
            return Optional.empty(); // inzwischen gelöscht oder verschoben
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        if (angaben.isDirectory()) {
            return Optional.of(new Eintrag.Ordner(ordner.mit(name)));
        }
        return angaben.isRegularFile()
                ? Optional.of(new Eintrag.Datei(
                        ordner.mit(name),
                        angaben.size(),
                        angaben.lastModifiedTime().toInstant()))
                : Optional.empty();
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

    private static void schliesse(Closeable offen) {
        try {
            offen.close();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
