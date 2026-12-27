package io.github.damaurer.wuehlmaus.zugaenge;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Optional;

/**
 * Die erlaubten Ziele als Datei: Das Backend schreibt sie, der Ausgang liest sie bei jeder Verbindung.
 *
 * <p>Je Zeile {@code Rechner Port heimnetz} oder {@code Rechner Port ueberall}.
 */
record Zieldatei(Path pfad) {

    enum Reichweite {
        HEIMNETZ,
        UEBERALL
    }

    void schreibe(List<Ziel> ziele) throws IOException {
        List<String> zeilen = ziele.stream()
                .map(ziel ->
                        ziel.rechner() + " " + ziel.port() + (ziel.ausserhalbErlaubt() ? " ueberall" : " heimnetz"))
                .distinct()
                .toList();
        // Erst daneben, damit der Ausgang nie eine halbe Datei liest.
        Path neu = pfad.resolveSibling(pfad.getFileName() + ".neu");
        Files.write(neu, zeilen);
        Files.move(neu, pfad, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    /** Leer, wenn das Ziel nicht eingestellt ist. Lässt sich die Datei nicht lesen, ist nichts erlaubt. */
    Optional<Reichweite> reichweite(String rechner, int port) {
        String gesucht = Heimnetz.einheitlich(rechner) + " " + port + " ";
        try {
            List<String> zeilen = Files.readAllLines(pfad);
            if (zeilen.contains(gesucht + "ueberall")) {
                return Optional.of(Reichweite.UEBERALL);
            }
            return zeilen.contains(gesucht + "heimnetz") ? Optional.of(Reichweite.HEIMNETZ) : Optional.empty();
        } catch (IOException e) {
            return Optional.empty();
        }
    }
}
