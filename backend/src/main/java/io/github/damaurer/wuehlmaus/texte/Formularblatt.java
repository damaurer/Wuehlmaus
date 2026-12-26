package io.github.damaurer.wuehlmaus.texte;

import io.github.damaurer.wuehlmaus.texte.Erkennung.Wortlage;
import io.github.damaurer.wuehlmaus.texte.Textsammler.Rohwort;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Was über eine Seite schon bekannt ist, bevor jemand darauf nach Feldern sucht.
 *
 * @param nr beginnt bei 1
 * @param drehung siehe {@link Erkennung}
 * @param unsicher ob viele Wörter falsch gelesen sind
 */
record Formularblatt(int nr, int drehung, boolean unsicher, List<Rohwort> woerter) {

    /** Was die Texterkennung so unsicher liest, ist meistens gar keine Schrift, sondern ein Muster unter dem Blatt. */
    private static final int SICHERHEIT_MINDESTENS = 20;

    static Formularblatt von(int nr, int drehung, boolean unsicher, String text, List<Wortlage> woerter) {
        return new Formularblatt(
                nr,
                drehung,
                unsicher,
                woerter.stream()
                        .filter(wort -> wort.sicherheit() >= SICHERHEIT_MINDESTENS)
                        .map(wort -> new Rohwort(
                                text.substring(wort.anfang(), wort.ende()),
                                new int[] {wort.links(), wort.oben(), wort.rechts(), wort.unten()}))
                        .toList());
    }

    static void schreibe(DataOutputStream ziel, List<Formularblatt> blaetter) throws IOException {
        ziel.writeInt(blaetter.size());
        for (Formularblatt blatt : blaetter) {
            ziel.writeInt(blatt.nr());
            ziel.writeInt(blatt.drehung());
            ziel.writeBoolean(blatt.unsicher());
            ziel.writeInt(blatt.woerter().size());
            for (Rohwort wort : blatt.woerter()) {
                ziel.writeUTF(wort.text());
                for (int kante : wort.lage()) {
                    ziel.writeInt(kante);
                }
            }
        }
    }

    static List<Formularblatt> lies(DataInputStream quelle) throws IOException {
        List<Formularblatt> blaetter = new ArrayList<>();
        for (int rest = quelle.readInt(); rest > 0; rest--) {
            int nr = quelle.readInt();
            int drehung = quelle.readInt();
            boolean unsicher = quelle.readBoolean();
            List<Rohwort> woerter = new ArrayList<>();
            for (int offen = quelle.readInt(); offen > 0; offen--) {
                woerter.add(new Rohwort(
                        quelle.readUTF(),
                        new int[] {quelle.readInt(), quelle.readInt(), quelle.readInt(), quelle.readInt()}));
            }
            blaetter.add(new Formularblatt(nr, drehung, unsicher, woerter));
        }
        return blaetter;
    }
}
