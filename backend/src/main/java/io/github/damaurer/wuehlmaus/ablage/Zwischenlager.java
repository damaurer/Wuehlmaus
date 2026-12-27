package io.github.damaurer.wuehlmaus.ablage;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Für Dateien, die noch nicht vollständig angekommen sind. Nur hier lässt sich etwas überschreiben und löschen.
 *
 * <p>Es liegt in der Ablage, weil dort der Platz ist: {@code /tmp} belegt im Container den Arbeitsspeicher. Beim
 * Auflisten der Ablage erscheint es nicht, und in die Sicherung kommt es auch nicht.
 */
@Component
public class Zwischenlager {

    static final String ORDNER = Ablagepfad.EIGENE + "zwischenlager";

    private static final Pattern NAME = Pattern.compile("[0-9a-z-]{1,80}");

    private final Dateiablage dateiablage;

    Zwischenlager(Dateiablage dateiablage) {
        this.dateiablage = dateiablage;
    }

    /** Wie viel schon da ist, 0 ohne Datei. */
    public long groesse(String name) throws IOException {
        Path datei = finde(name);
        return Files.isRegularFile(datei, LinkOption.NOFOLLOW_LINKS) ? Files.size(datei) : 0;
    }

    /** Schreibt ab dieser Stelle weiter. Danach übersteht das Stück auch einen Stromausfall. */
    public void schreibe(String name, long ab, byte[] stueck) throws IOException {
        try (FileChannel kanal = oeffne(name)) {
            kanal.truncate(ab);
            ByteBuffer daten = ByteBuffer.wrap(stueck);
            long stelle = ab;
            while (daten.hasRemaining()) {
                stelle += kanal.write(daten, stelle);
            }
            kanal.force(true);
        }
    }

    /** Eine ganze Datei. Gab es sie schon, ersetzt die neue sie. Schließt {@code inhalt} nicht. */
    public Pruefsumme schreibe(String name, InputStream inhalt) throws IOException {
        try (FileChannel kanal = oeffne(name)) {
            kanal.truncate(0);
            return Pruefsumme.uebertrage(inhalt, Channels.newOutputStream(kanal));
        }
    }

    /**
     * Wo die Datei liegt, zum Lesen.
     *
     * @throws NoSuchFileException wenn es sie nicht gibt
     */
    public Path datei(String name) throws IOException {
        Path datei = finde(name);
        if (!Files.isRegularFile(datei, LinkOption.NOFOLLOW_LINKS)) {
            throw new NoSuchFileException(name);
        }
        return datei;
    }

    public void entferne(String name) throws IOException {
        Files.deleteIfExists(finde(name));
    }

    /** Entfernt alles, woran seit diesem Zeitpunkt niemand mehr geschrieben hat, außer diesen Dateien. */
    public void raeumeAuf(Instant grenze, Set<String> ausser) throws IOException {
        Path ordner = ordner();
        try (DirectoryStream<Path> dateien = Files.newDirectoryStream(ordner)) {
            for (Path datei : dateien) {
                if (!ausser.contains(datei.getFileName().toString())
                        && Files.isRegularFile(datei, LinkOption.NOFOLLOW_LINKS)
                        && Files.getLastModifiedTime(datei).toInstant().isBefore(grenze)) {
                    Files.deleteIfExists(datei);
                }
            }
        } catch (NoSuchFileException e) {
            // Es gab noch nie etwas zu lagern, oder jemand anders war schneller.
        } catch (DirectoryIteratorException e) {
            throw e.getCause();
        }
    }

    /** Wie viele Byte in die ganze Ablage noch passen. Sagt der Speicher es nicht, gilt er als groß genug. */
    public long frei() throws IOException {
        dateiablage.ordner().pruefeErreichbar();
        FileStore speicher = Files.getFileStore(dateiablage.ordner().wurzel);
        return speicher.getTotalSpace() <= 0 ? Long.MAX_VALUE : speicher.getUsableSpace();
    }

    private FileChannel oeffne(String name) throws IOException {
        Path datei = finde(name);
        Files.createDirectories(datei.getParent());
        return FileChannel.open(datei, StandardOpenOption.CREATE, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
    }

    private Path finde(String name) throws IOException {
        if (!NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("Kein Name für das Zwischenlager");
        }
        return ordner().resolve(name);
    }

    private Path ordner() throws IOException {
        OrdnerAblage ablage = dateiablage.ordner();
        ablage.pruefeErreichbar();
        return ablage.wurzel.resolve(ORDNER);
    }
}
