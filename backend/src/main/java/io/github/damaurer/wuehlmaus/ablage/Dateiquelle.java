package io.github.damaurer.wuehlmaus.ablage;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.NoSuchFileException;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Ein Ort mit Dateien, an dem die Wühlmaus nur liest. Ändern lässt sich hierüber nichts.
 *
 * <p>Jede Methode wirft {@link AblageNichtErreichbar}, wenn der Ort als Ganzes fehlt, und {@link
 * NoSuchFileException} nur, wenn er da ist und die Datei darin nicht.
 */
public interface Dateiquelle {

    /**
     * Nennt Dateien und Ordner, die unmittelbar in diesem Ordner liegen, ohne feste Reihenfolge und
     * ohne alle im Speicher zu halten. Der Stream muss geschlossen werden. Scheitert das Auflisten
     * mittendrin, wirft er {@link java.io.UncheckedIOException}, statt vorzeitig zu enden.
     */
    Stream<Eintrag> listeAuf(Ablagepfad ordner) throws IOException;

    /** Der Aufrufer schließt den Stream. */
    InputStream lies(Ablagepfad datei) throws IOException;

    Pruefsumme pruefsumme(Ablagepfad datei) throws IOException;

    /** Größe und Zeitpunkt einer einzelnen Datei, wie beim Auflisten. */
    Eintrag.Datei angaben(Ablagepfad datei) throws IOException;

    /**
     * Meldet Ordner, in denen sich gerade etwas ändert, bis zum Schließen und in einem eigenen Thread.
     * Das beschleunigt nur: Meldungen können fehlen, bei Netzwerkfreigaben vor allem die über
     * Änderungen durch andere Geräte. Verlässlich ist nur regelmäßiges Auflisten. Bei {@link
     * Ablagepfad#WURZEL} kann die Änderung überall liegen.
     *
     * @return leer, wenn diese Art von Ablage nichts melden kann
     */
    Optional<Closeable> beobachte(Consumer<Ablagepfad> geaendert) throws IOException;
}
