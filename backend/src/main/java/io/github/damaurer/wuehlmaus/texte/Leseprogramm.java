package io.github.damaurer.wuehlmaus.texte;

import ch.qos.logback.classic.LoggerContext;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Path;
import org.slf4j.LoggerFactory;

/**
 * Läuft in einem eigenen Prozess, den {@link Leseprozesse} startet, und liest dort eine Datei nach der
 * anderen. Bekommt über die Eingabe Pfad, Namen und Seite und antwortet über die Ausgabe mit einer
 * {@link Lesung} oder, wenn eine Seite genannt ist, mit deren {@link Erkennung}. Schließt das Backend die Eingabe oder endet es, endet auch dieser Prozess.
 */
final class Leseprogramm {

    /** Statt einer Seite: den Text der ganzen Datei lesen, ohne Texterkennung. */
    static final int ALLE_SEITEN = 0;

    private Leseprogramm() {}

    public static void main(String[] angaben) throws IOException {
        PrintStream ausgabe = System.out;
        System.setOut(System.err); // Eine Bibliothek, die etwas ausgibt, brächte sonst die Antwort durcheinander.
        // Meldungen der Bibliotheken enthalten Inhalte und gehören in kein Protokoll.
        ((LoggerContext) LoggerFactory.getILoggerFactory()).stop();

        Dateileser leser = new Dateileser();
        var ein = new DataInputStream(System.in);
        var aus = new DataOutputStream(new BufferedOutputStream(ausgabe));
        while (true) {
            Path datei;
            try {
                datei = Path.of(ein.readUTF());
            } catch (EOFException e) {
                return;
            }
            String name = ein.readUTF();
            int seite = ein.readInt();
            if (seite == ALLE_SEITEN) {
                leser.lies(datei, name).schreibe(aus);
            } else {
                leser.erkenne(datei, name, seite).schreibe(aus);
            }
        }
    }
}
