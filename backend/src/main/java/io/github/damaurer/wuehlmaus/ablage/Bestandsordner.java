package io.github.damaurer.wuehlmaus.ablage;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Der Ordner mit Dokumenten, die es schon vor der Wühlmaus gab. Sie liest ihn nur.
 *
 * <p>Ein Kennzeichen wie in der Dateiablage kann hier nicht liegen. Ein leerer Ordner gilt deshalb als
 * nicht erreichbar: Meistens ist die Freigabe nicht eingehängt oder der Pfad falsch.
 */
@Component
public class Bestandsordner {

    private static final String FOLGE = " Vorhandene Dokumente werden deshalb gerade nicht eingelesen. ";

    private final @Nullable Leser leser;

    /** @param ordner leer, wenn es keinen Bestand gibt */
    Bestandsordner(@Value("${wuehlmaus.bestand.ordner}") String ordner) {
        leser = ordner.isBlank()
                ? null
                : new Leser(Path.of(ordner).toAbsolutePath().normalize());
    }

    /** Leer, wenn keiner eingestellt ist. */
    public Optional<Dateiquelle> quelle() {
        return Optional.ofNullable(leser);
    }

    /** Warum sich der Ordner nicht lesen lässt und was dagegen hilft. Kann bei einer Freigabe lange dauern. */
    public Optional<String> sucheProblem() {
        if (leser == null) {
            return Optional.empty();
        }
        try {
            return leser.istLeer()
                    ? Optional.of("Der Ordner mit den vorhandenen Dokumenten ist leer oder nicht eingehängt." + FOLGE
                            + "Prüfe den Pfad in der .env und ob die Freigabe eingehängt ist, und starte das Backend"
                            + " neu.")
                    : Optional.empty();
        } catch (IOException e) {
            return Optional.of("Die Wühlmaus darf den Ordner mit den vorhandenen Dokumenten nicht lesen, oder er fehlt."
                    + FOLGE + "Prüfe den Pfad in der .env und gib ihr Leserechte, wie es die Anleitung beschreibt.");
        }
    }

    private static final class Leser extends Ordnerleser {

        Leser(Path wurzel) {
            super(wurzel);
        }

        boolean istLeer() throws IOException {
            try (DirectoryStream<Path> inhalt = Files.newDirectoryStream(wurzel)) {
                return !inhalt.iterator().hasNext();
            }
        }

        @Override
        void pruefeErreichbar() throws AblageNichtErreichbar {
            boolean leer;
            try {
                leer = istLeer();
            } catch (IOException e) {
                throw new AblageNichtErreichbar("Der Ordner mit den vorhandenen Dokumenten lässt sich nicht lesen.");
            }
            if (leer) {
                throw new AblageNichtErreichbar("Der Ordner mit den vorhandenen Dokumenten ist leer.");
            }
        }
    }
}
