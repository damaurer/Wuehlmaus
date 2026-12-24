package io.github.damaurer.wuehlmaus.ablage;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

/** Macht einen Ordner zur Ablage einer Installation, die aus einer Sicherung kommt. */
public final class Ablagewiederherstellung {

    /** Der Ordner gehört zu einer anderen Installation, und es liegen Dateien darin. */
    public static final class GehoertAnderer extends IOException {}

    private Ablagewiederherstellung() {}

    /**
     * Setzt das Kennzeichen, ohne an vorhandenen Dateien etwas zu ändern. Ein anderes ersetzt es nur, solange der Ordner
     * sonst leer ist, etwa nach einem ersten Start auf dem neuen Gerät.
     *
     * @param kennung aus der gesicherten Datenbank
     */
    public static Ablage oeffne(Path ordner, UUID kennung) throws IOException {
        Path wurzel = ordner.toAbsolutePath().normalize();
        if (!Files.isDirectory(wurzel) || !Files.isWritable(wurzel)) {
            throw new AblageNichtErreichbar("Der Ordner für die Dokumente fehlt oder lässt sich nicht beschreiben.");
        }
        Optional<String> vorhanden = OrdnerAblage.liesKennzeichen(wurzel);
        if (!vorhanden.equals(Optional.of(kennung.toString()))) {
            if (vorhanden.isPresent()) {
                if (enthaeltDateien(wurzel)) {
                    throw new GehoertAnderer();
                }
                Files.delete(wurzel.resolve(OrdnerAblage.KENNZEICHEN));
            }
            OrdnerAblage.schreibeKennzeichen(wurzel, kennung);
        }
        return new OrdnerAblage(wurzel, kennung);
    }

    private static boolean enthaeltDateien(Path wurzel) throws IOException {
        try (Stream<Path> alles = Files.walk(wurzel)) {
            return alles.anyMatch(pfad -> !Files.isDirectory(pfad, LinkOption.NOFOLLOW_LINKS)
                    && !pfad.getFileName().toString().startsWith(Ablagepfad.EIGENE));
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
    }
}
