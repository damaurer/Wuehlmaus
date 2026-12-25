package io.github.damaurer.wuehlmaus.ablage;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Bringt das offene Archiv aus dem obersten Ordner der Ablage in seinen eigenen. Solange das läuft, gilt die Ablage als
 * nicht erreichbar, es kommt also nichts dazwischen. Nach einem Abbruch geht es mit dem Rest weiter.
 */
final class Archivumzug {

    /** So tief wird nachgesehen, ob jemand den Ordner über der Ablage eingestellt hat. */
    private static final int TIEFE = 3;

    private Archivumzug() {}

    static boolean hatDateien(Path ordner) throws IOException {
        if (!Files.isDirectory(ordner)) {
            return false;
        }
        try (Stream<Path> dateien = dateien(ordner)) {
            return dateien.findAny().isPresent();
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
    }

    private static Stream<Path> dateien(Path ordner) throws IOException {
        return Files.walk(ordner)
                .filter(pfad -> Files.isRegularFile(pfad, LinkOption.NOFOLLOW_LINKS)
                        && !pfad.getFileName().toString().startsWith(Ablagepfad.EIGENE));
    }

    /** Ob diese Ablage in dem Ordner liegt oder er selbst ist. Dann wäre mit ihm auch Beschränktes offen. */
    static boolean enthaeltAblage(Path ordner, UUID kennung) {
        return enthaeltAblage(ordner, kennung.toString(), TIEFE);
    }

    private static boolean enthaeltAblage(Path ordner, String kennung, int tiefe) {
        try {
            if (OrdnerAblage.liesKennzeichen(ordner).equals(Optional.of(kennung))) {
                return true;
            }
            if (tiefe == 0) {
                return false;
            }
            try (DirectoryStream<Path> kinder =
                    Files.newDirectoryStream(ordner, kind -> Files.isDirectory(kind, LinkOption.NOFOLLOW_LINKS))) {
                for (Path kind : kinder) {
                    if (enthaeltAblage(kind, kennung, tiefe - 1)) {
                        return true;
                    }
                }
            }
        } catch (IOException | DirectoryIteratorException e) {
            // Was sich nicht lesen lässt, ist auch nicht die eigene Ablage.
        }
        return false;
    }

    /** @throws FileAlreadyExistsException wenn dort unter demselben Namen etwas anderes liegt. Beides bleibt */
    static void verlagere(Path wurzel, Path archiv, UUID kennung) throws IOException {
        Path bisher = wurzel.resolve(Bereiche.OFFEN);
        if (!Files.isDirectory(bisher) || Files.isSameFile(bisher, archiv)) {
            return;
        }
        List<Path> dateien;
        try (Stream<Path> alle = dateien(bisher)) {
            dateien = alle.toList();
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
        OrdnerAblage alt = new OrdnerAblage(wurzel, kennung);
        OrdnerAblage neu = new OrdnerAblage(wurzel, kennung, archiv);
        for (Path datei : dateien) {
            Ablagepfad pfad = Ablagepfad.WURZEL;
            for (Path teil : wurzel.relativize(datei)) {
                pfad = pfad.mit(teil.toString());
            }
            verlagere(alt, neu, pfad);
        }
    }

    private static void verlagere(OrdnerAblage alt, OrdnerAblage neu, Ablagepfad pfad) throws IOException {
        Pruefsumme inhalt = alt.berechne(pfad);
        try {
            if (!neu.berechne(pfad).equals(inhalt)) {
                throw new FileAlreadyExistsException(pfad.wert());
            }
        } catch (NoSuchFileException e) {
            neu.kopiereAus(alt, pfad, pfad, inhalt);
            if (!neu.berechne(pfad).equals(inhalt)) {
                neu.entferne(pfad);
                throw new IOException("Die Kopie stimmt nicht überein, die Quelle bleibt stehen");
            }
        }
        alt.entferne(pfad);
    }
}
