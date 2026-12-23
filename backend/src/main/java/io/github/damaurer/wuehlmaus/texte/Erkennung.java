package io.github.damaurer.wuehlmaus.texte;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Was die Texterkennung auf einer Seite gefunden hat. Geht als Folge von Bytes vom {@link Leseprogramm}
 * ans Backend.
 *
 * @param guete wie sicher der Text stimmt, von 0 bis 100. Fehlt bei leeren Seiten.
 * @param drehung um so viel Grad im Uhrzeigersinn ist die Seite zu drehen, damit die Schrift aufrecht steht
 */
record Erkennung(String text, @Nullable Integer guete, int drehung, List<Wortlage> woerter) {

    /** Darunter ist meistens mehr als jedes zwanzigste Wort falsch, siehe docs/messungen/texterkennung.md. */
    static final int GUETE_MINDESTENS = 88;

    /** Es ist etwas auf der Seite, aber es ließ sich nicht lesen. */
    static final Erkennung UNLESBAR = new Erkennung("", 0, 0, List.of());

    /** Eine Rückseite ohne Inhalt. */
    static final Erkennung LEER = new Erkennung("", null, 0, List.of());

    /**
     * Wo ein Wort auf der aufrecht gedrehten Seite steht, in Zehntausendsteln ihrer Breite und Höhe.
     * Nichts davon hängt an der Auflösung, mit der gelesen wurde.
     *
     * @param anfang erstes Zeichen in {@code text}
     * @param ende hinter dem letzten Zeichen in {@code text}
     * @param sicherheit von 0 bis 100, bei Text aus einer PDF-Datei immer 100
     */
    record Wortlage(int anfang, int ende, int links, int oben, int rechts, int unten, int sicherheit) {}

    boolean unsicher() {
        return guete != null && guete < GUETE_MINDESTENS;
    }

    void schreibe(DataOutputStream ziel) throws IOException {
        byte[] inhalt = text.getBytes(StandardCharsets.UTF_8);
        ziel.writeInt(inhalt.length);
        ziel.write(inhalt);
        ziel.writeInt(guete == null ? -1 : guete);
        ziel.writeInt(drehung);
        schreibe(ziel, woerter);
        ziel.flush();
    }

    static Erkennung lies(DataInputStream quelle) throws IOException {
        byte[] inhalt = new byte[quelle.readInt()];
        quelle.readFully(inhalt);
        int guete = quelle.readInt();
        int drehung = quelle.readInt();
        return new Erkennung(
                new String(inhalt, StandardCharsets.UTF_8), guete < 0 ? null : guete, drehung, liesWoerter(quelle));
    }

    static void schreibe(DataOutputStream ziel, List<Wortlage> woerter) throws IOException {
        ziel.writeInt(woerter.size());
        for (Wortlage wort : woerter) {
            ziel.writeInt(wort.anfang());
            ziel.writeInt(wort.ende());
            ziel.writeInt(wort.links());
            ziel.writeInt(wort.oben());
            ziel.writeInt(wort.rechts());
            ziel.writeInt(wort.unten());
            ziel.writeInt(wort.sicherheit());
        }
    }

    static List<Wortlage> liesWoerter(DataInputStream quelle) throws IOException {
        int anzahl = quelle.readInt();
        List<Wortlage> woerter = new ArrayList<>(anzahl);
        for (int i = 0; i < anzahl; i++) {
            woerter.add(new Wortlage(
                    quelle.readInt(),
                    quelle.readInt(),
                    quelle.readInt(),
                    quelle.readInt(),
                    quelle.readInt(),
                    quelle.readInt(),
                    quelle.readInt()));
        }
        return woerter;
    }
}
