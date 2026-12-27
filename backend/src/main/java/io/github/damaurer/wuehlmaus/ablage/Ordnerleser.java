package io.github.damaurer.wuehlmaus.ablage;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.temporal.ChronoUnit;
import java.util.Iterator;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Liest aus einem Ordner, den das Betriebssystem bereitstellt.
 *
 * <p>Symbolische Verknüpfungen werden nicht verfolgt, sie könnten aus dem Ordner hinausführen.
 */
abstract class Ordnerleser implements Dateiquelle {

    private static final Logger LOG = LoggerFactory.getLogger(Ordnerleser.class);

    @FunctionalInterface
    interface Vorgang<T> {
        T fuehreAus() throws IOException;
    }

    final Path wurzel;

    Ordnerleser(Path wurzel) {
        this.wurzel = wurzel;
    }

    /** Sieht nach, ob der Ordner als Ganzes da ist. */
    abstract void pruefeErreichbar() throws AblageNichtErreichbar;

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
        return erreichbar(() -> berechne(datei));
    }

    /** Wie {@link #pruefsumme}, auch solange die Ablage noch nicht fertig eingerichtet ist. */
    Pruefsumme berechne(Ablagepfad datei) throws IOException {
        try (InputStream inhalt = Files.newInputStream(findeDatei(datei), LinkOption.NOFOLLOW_LINKS)) {
            return Pruefsumme.uebertrage(inhalt, OutputStream.nullOutputStream());
        }
    }

    @Override
    public Eintrag.Datei angaben(Ablagepfad datei) throws IOException {
        return erreichbar(() -> {
            BasicFileAttributes angaben =
                    Files.readAttributes(finde(datei), BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!angaben.isRegularFile()) {
                throw new NoSuchFileException(datei.wert());
            }
            return datei(datei, angaben);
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
    <T> T erreichbar(Vorgang<T> vorgang) throws IOException {
        pruefeErreichbar();
        try {
            return vorgang.fuehreAus();
        } catch (IOException e) {
            pruefeErreichbar();
            throw e;
        }
    }

    Path finde(Ablagepfad gesucht) throws IOException {
        Path pfad = wurzel;
        for (String teil : gesucht.teile()) {
            Path woanders = pfad.equals(wurzel) ? woanders(teil).orElse(null) : null;
            if (woanders != null) {
                pfad = woanders;
                continue;
            }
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

    /** Wo dieser oberste Ordner liegt, wenn er nicht in {@link #wurzel} liegt. */
    Optional<Path> woanders(String oberster) {
        return Optional.empty();
    }

    Path findeDatei(Ablagepfad gesucht) throws IOException {
        Path pfad = finde(gesucht);
        if (!Files.isRegularFile(pfad, LinkOption.NOFOLLOW_LINKS)) {
            throw new NoSuchFileException(gesucht.wert());
        }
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
        return angaben.isRegularFile() ? Optional.of(datei(ordner.mit(name), angaben)) : Optional.empty();
    }

    private static Eintrag.Datei datei(Ablagepfad pfad, BasicFileAttributes angaben) {
        return new Eintrag.Datei(
                pfad, angaben.size(), angaben.lastModifiedTime().toInstant().truncatedTo(ChronoUnit.MICROS));
    }

    private static void schliesse(Closeable offen) {
        try {
            offen.close();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
