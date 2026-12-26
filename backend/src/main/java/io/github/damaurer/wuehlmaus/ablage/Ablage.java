package io.github.damaurer.wuehlmaus.ablage;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.FileAlreadyExistsException;

/**
 * Alles, was die Wühlmaus mit Dateien tun kann, unabhängig davon, wo sie liegen. Einen Inhalt zu
 * ersetzen, ist absichtlich nicht möglich.
 *
 * <p>Was jede Umsetzung leisten muss, prüft der gemeinsame Testsatz {@code AblageTestsatz}.
 */
public interface Ablage extends Dateiquelle {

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
     * Bringt ein {@link #verschiebe} zu Ende, das vielleicht mittendrin abgebrochen ist, egal an welcher
     * Stelle. Danach gibt es die Datei nur noch unter dem Ziel. Nur für ein Ziel, das vor dem ersten Versuch
     * frei war: Eine leere Datei dort gilt als Rest davon.
     *
     * <p>Fehlt die Quelle und liegt am Ziel etwas, gilt es als verschoben, auch mit anderem Inhalt. Den prüft
     * der Aufrufer.
     *
     * @param inhalt den die Datei beim ersten Versuch hatte
     * @throws FileAlreadyExistsException wenn unter dem Ziel etwas anderes liegt und die Quelle noch da ist.
     *     Beides bleibt unverändert.
     */
    void vollende(Ablagepfad von, Ablagepfad nach, Pruefsumme inhalt) throws IOException;

    /**
     * Löscht eine Datei für immer. Nur für gelöschte Dokumente und für E-Mails, die nicht hinausgingen. Fehlt sie schon,
     * ist alles gut, denn vielleicht ist nur ein früherer Versuch abgebrochen.
     */
    void loesche(Ablagepfad datei) throws IOException;

    /** Samt den Ordnern darüber. Gibt es ihn schon, ändert sich nichts. */
    void legeOrdnerAn(Ablagepfad ordner) throws IOException;
}
