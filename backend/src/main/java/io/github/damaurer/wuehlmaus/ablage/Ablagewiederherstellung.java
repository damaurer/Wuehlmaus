package io.github.damaurer.wuehlmaus.ablage;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/** Macht einen Ordner zur Ablage einer Installation, die aus einer Sicherung kommt. */
public final class Ablagewiederherstellung {

    /** Der Ordner gehört zu einer anderen Installation, und es liegen Dateien darin. */
    public static final class GehoertAnderer extends IOException {}

    private Ablagewiederherstellung() {}

    /**
     * Setzt das Kennzeichen, ohne an vorhandenen Dateien etwas zu ändern. Ein anderes ersetzt es nur, solange der Ordner
     * sonst leer ist, etwa nach einem ersten Start auf dem neuen Gerät.
     *
     * @param archivordner für das offene Archiv, {@code null}, wenn es keinen eigenen hat
     * @param kennung aus der gesicherten Datenbank
     */
    public static Ablage oeffne(Path ordner, @Nullable Path archivordner, UUID kennung) throws IOException {
        Path wurzel = beschreibbar(ordner);
        if (raeumeFremdesKennzeichenWeg(wurzel, kennung.toString())) {
            OrdnerAblage.schreibeKennzeichen(wurzel, kennung);
        }
        if (archivordner == null) {
            Files.deleteIfExists(wurzel.resolve(OrdnerAblage.GETRENNT));
            return new OrdnerAblage(wurzel, kennung);
        }
        Path archiv = beschreibbar(archivordner);
        if (Archivumzug.enthaeltAblage(archiv, kennung)) {
            throw new AblageNichtErreichbar(
                    "Der Ordner WUEHLMAUS_ARCHIV enthält die Dateiablage. Nimm dafür einen eigenen Ordner.");
        }
        raeumeFremdesKennzeichenWeg(archiv, OrdnerAblage.archivkennzeichen(kennung));
        OrdnerAblage.trenneArchiv(wurzel, archiv, kennung);
        return new OrdnerAblage(wurzel, kennung, archiv);
    }

    private static Path beschreibbar(Path ordner) throws AblageNichtErreichbar {
        Path pfad = ordner.toAbsolutePath().normalize();
        if (!Files.isDirectory(pfad) || !Files.isWritable(pfad)) {
            throw new AblageNichtErreichbar("Der Ordner für die Dokumente fehlt oder lässt sich nicht beschreiben.");
        }
        return pfad;
    }

    /** @return ob danach eines fehlt */
    private static boolean raeumeFremdesKennzeichenWeg(Path wurzel, String erwartet) throws IOException {
        Optional<String> vorhanden = OrdnerAblage.liesKennzeichen(wurzel);
        if (vorhanden.equals(Optional.of(erwartet))) {
            return false;
        }
        if (vorhanden.isPresent()) {
            if (enthaeltDateien(wurzel)) {
                throw new GehoertAnderer();
            }
            Files.delete(wurzel.resolve(OrdnerAblage.KENNZEICHEN));
        }
        return true;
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
