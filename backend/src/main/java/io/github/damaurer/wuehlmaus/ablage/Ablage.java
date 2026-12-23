package io.github.damaurer.wuehlmaus.ablage;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.NoSuchFileException;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Alles, was die Wühlmaus mit Dateien tun kann, unabhängig davon, wo sie liegen. Ersetzen und Löschen
 * gibt es absichtlich nicht.
 *
 * <p>Jede Methode wirft {@link AblageNichtErreichbar}, wenn die Ablage als Ganzes fehlt, und {@link
 * NoSuchFileException} nur, wenn sie da ist und die Datei darin nicht. Was jede Umsetzung leisten
 * muss, prüft der gemeinsame Testsatz {@code AblageTestsatz}.
 */
public interface Ablage {

    /**
     * Nennt Dateien und Ordner, die unmittelbar in diesem Ordner liegen, ohne feste Reihenfolge und
     * ohne alle im Speicher zu halten. Der Stream muss geschlossen werden. Scheitert das Auflisten
     * mittendrin, wirft er {@link java.io.UncheckedIOException}, statt vorzeitig zu enden.
     */
    Stream<Eintrag> listeAuf(Ablagepfad ordner) throws IOException;

    /** Der Aufrufer schließt den Stream. */
    InputStream lies(Ablagepfad datei) throws IOException;

    Pruefsumme pruefsumme(Ablagepfad datei) throws IOException;

    /**
     * Legt eine neue Datei an, samt fehlenden Ordnern. Unter ihrem Namen erscheint sie erst, wenn sie
     * vollständig ist. Schließt {@code inhalt} nicht.
     *
     * @throws FileAlreadyExistsException wenn es unter dem Pfad schon etwas gibt. Es bleibt unverändert.
     *     Ob es derselbe Inhalt ist, etwa nach einem abgebrochenen Versuch, zeigt {@link #pruefsumme}.
     */
    Pruefsumme schreibe(Ablagepfad ziel, InputStream inhalt) throws IOException;

    /**
     * Verschiebt eine Datei oder benennt sie um, fehlende Ordner entstehen dabei. Bricht das ab, ist
     * die Datei vollständig unter mindestens einem der beiden Pfade vorhanden. Ein zweiter Versuch
     * vollendet es, oder er meldet das Ziel als belegt, wenn dort schon eine Kopie liegt.
     * Ausnahme: Ändert sich nur die Groß- und Kleinschreibung und unterscheidet der Speicher sie nicht,
     * kann die Datei nach einem Absturz unter einem Zwischennamen im selben Ordner liegen.
     *
     * @throws FileAlreadyExistsException wenn es unter dem Ziel schon etwas anderes gibt. Beides bleibt
     *     unverändert.
     */
    void verschiebe(Ablagepfad von, Ablagepfad nach) throws IOException;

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
