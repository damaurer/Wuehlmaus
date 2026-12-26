package io.github.damaurer.wuehlmaus.texte;

import io.github.damaurer.wuehlmaus.texte.Kontoexport.Art;
import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveInputStream;

/** Ein ZIP-Archiv, in dem nur Kontoauszüge nach CAMT liegen. Manche Banken bieten sie so an, eine Datei je Tag. */
final class Auszugsarchiv {

    /** Mehr hat kein Export, auch nicht über Jahre. Schützt den Arbeitsspeicher. */
    private static final int BYTES_HOECHSTENS = 60_000_000;

    private static final int DATEIEN_HOECHSTENS = 2_000;

    private Auszugsarchiv() {}

    /** Leer, sobald etwas anderes darin liegt oder sich nicht lesen lässt. */
    static Optional<Kontoexport> lies(Path datei) {
        List<List<String>> zeilen = new ArrayList<>();
        int frei = BYTES_HOECHSTENS;
        int dateien = 0;
        try (ZipArchiveInputStream zip =
                new ZipArchiveInputStream(new BufferedInputStream(Files.newInputStream(datei)))) {
            for (ZipArchiveEntry eintrag = zip.getNextEntry(); eintrag != null; eintrag = zip.getNextEntry()) {
                if (eintrag.isDirectory()) {
                    continue;
                }
                if (++dateien > DATEIEN_HOECHSTENS || !zip.canReadEntryData(eintrag)) {
                    return Optional.empty();
                }
                byte[] inhalt = zip.readNBytes(frei + 1);
                frei -= inhalt.length;
                Optional<Kontoexport> auszug =
                        frei < 0 ? Optional.empty() : CamtLeser.lies(new ByteArrayInputStream(inhalt));
                if (auszug.isEmpty()) {
                    return Optional.empty();
                }
                zeilen.addAll(auszug.get().zeilen());
            }
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
        return dateien == 0 ? Optional.empty() : Optional.of(new Kontoexport(Art.CAMT, "", zeilen));
    }
}
