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
 * anderen. Bekommt über die Eingabe Pfad, Namen, {@link Aufgabe}, Seite und Drehung und antwortet über
 * die Ausgabe. Schließt das Backend die Eingabe oder endet es, endet auch dieser Prozess.
 */
final class Leseprogramm {

    enum Aufgabe {
        /** Den Text der ganzen Datei lesen, ohne Texterkennung. Antwort: {@link Lesung} */
        LESEN,
        /** Den Text auf dem Bild einer Seite erkennen. Antwort: {@link Erkennung} */
        ERKENNEN,
        /** Eine Seite zeichnen. Antwort: Länge und JPEG, Länge 0, wenn es nicht geht */
        ZEIGEN
    }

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
            Aufgabe aufgabe = Aufgabe.values()[ein.readByte()];
            int seite = ein.readInt();
            int drehung = ein.readInt();
            switch (aufgabe) {
                case LESEN -> leser.lies(datei, name).schreibe(aus);
                case ERKENNEN -> leser.erkenne(datei, name, seite).schreibe(aus);
                case ZEIGEN -> {
                    byte[] jpeg = leser.zeige(datei, name, seite, drehung);
                    aus.writeInt(jpeg == null ? 0 : jpeg.length);
                    if (jpeg != null) {
                        aus.write(jpeg);
                    }
                    aus.flush();
                }
            }
        }
    }
}
