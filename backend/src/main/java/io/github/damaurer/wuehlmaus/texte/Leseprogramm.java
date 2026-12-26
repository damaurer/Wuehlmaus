package io.github.damaurer.wuehlmaus.texte;

import ch.qos.logback.classic.LoggerContext;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Feldeintrag;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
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
        ZEIGEN,
        /** Die Felder eines Formulars lesen. Antwort: ob es eines ist, dann {@link Formularinhalt} */
        FORMULAR_LESEN,
        /**
         * Eine Kopie mit gefüllten Feldern schreiben. Danach kommen Anzahl und Einträge. Antwort: Länge und Datei, Länge
         * 0, wenn es nicht geht
         */
        FORMULAR_FUELLEN,
        /** Dasselbe, aber die Antwort ist eine Seite der Kopie als JPEG. Nur bei PDF, sonst Länge 0 */
        FORMULAR_ZEIGEN
    }

    private Leseprogramm() {}

    public static void main(String[] angaben) throws IOException {
        PrintStream ausgabe = System.out;
        System.setOut(System.err); // Eine Bibliothek, die etwas ausgibt, brächte sonst die Antwort durcheinander.
        // Meldungen der Bibliotheken enthalten Inhalte und gehören in kein Protokoll.
        ((LoggerContext) LoggerFactory.getILoggerFactory()).stop();

        Dateileser leser = new Dateileser();
        Formularleser formulare = new Formularleser();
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
                case ZEIGEN -> antworte(leser.zeige(datei, name, seite, drehung), aus);
                case FORMULAR_LESEN -> {
                    Formularinhalt formular = formulare.lies(datei, name);
                    aus.writeBoolean(formular != null);
                    if (formular != null) {
                        formular.schreibe(aus);
                    }
                    aus.flush();
                }
                case FORMULAR_FUELLEN -> antworte(formulare.fuelle(datei, name, liesEintraege(ein)), aus);
                case FORMULAR_ZEIGEN -> antworte(formulare.zeige(datei, name, liesEintraege(ein), seite, drehung), aus);
            }
        }
    }

    private static List<Feldeintrag> liesEintraege(DataInputStream ein) throws IOException {
        int anzahl = ein.readInt();
        List<Feldeintrag> eintraege = new ArrayList<>();
        for (int i = 0; i < anzahl; i++) {
            eintraege.add(new Feldeintrag(ein.readInt(), ein.readUTF(), ein.readInt(), ein.readBoolean()));
        }
        return eintraege;
    }

    private static void antworte(byte @Nullable [] inhalt, DataOutputStream aus) throws IOException {
        aus.writeInt(inhalt == null ? 0 : inhalt.length);
        if (inhalt != null) {
            aus.write(inhalt);
        }
        aus.flush();
    }
}
