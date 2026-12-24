package io.github.damaurer.wuehlmaus.ablage;

import io.github.damaurer.wuehlmaus.api.Text;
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
    public Optional<Text> sucheProblem() {
        if (leser == null) {
            return Optional.empty();
        }
        try {
            return leser.istLeer() ? Optional.of(Text.von("bestand.leer")) : Optional.empty();
        } catch (IOException e) {
            return Optional.of(Text.von("bestand.nichtLesbar"));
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
