package io.github.damaurer.wuehlmaus.texte;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Was ein Formular in seiner Datei an Feldern mitbringt.
 *
 * @param gesperrt lässt sich nicht ausfüllen, weil es schon unterschrieben ist oder die Datei es verbietet
 * @param unvollstaendig es gibt mehr Felder, als gelesen wurden
 * @param ohneFelder die Datei selbst kennt keine Felder, die App hat sie am Aussehen der Seiten erkannt. Dann schreibt sie
 *     auf die Seite, statt Felder zu füllen
 * @param unsicher nur ohne Felder: Wahrscheinlich fehlen welche oder liegen daneben
 * @param felder in der Reihenfolge, in der man sie liest, die Nummern beginnen bei 1
 * @param text der ganze Text, mit einer Marke an der Stelle jedes Feldes, siehe {@link #marke}
 */
public record Formularinhalt(
        boolean gesperrt,
        boolean unvollstaendig,
        boolean ohneFelder,
        boolean unsicher,
        List<Formularfeld> felder,
        String text) {

    /** Mit Feldern, die in der Datei stehen. */
    public Formularinhalt(boolean gesperrt, boolean unvollstaendig, List<Formularfeld> felder, String text) {
        this(gesperrt, unvollstaendig, false, false, felder, text);
    }

    /** Steht kleingeschrieben in der Datenbank. */
    public enum Feldart {
        TEXT,
        ANKREUZEN,
        /** Eine Liste zum Auswählen */
        AUSWAHL,
        UNTERSCHRIFT
    }

    /**
     * @param seite beginnt bei 1. Word kennt keine festen Seiten, dort ist es immer 1
     * @param beschriftung was beim Feld steht, manchmal leer
     * @param eingetragen was schon darin steht. Fehlt bei leeren Feldern. Bei einem Kästchen {@link #ANGEKREUZT}, bei
     *     einer Auswahl eine der Optionen
     * @param laenge so viele Zeichen passen hinein. Fehlt, wenn es keine Grenze gibt
     * @param optionen nur bei {@link Feldart#AUSWAHL}, in der Reihenfolge der Datei. Leere stehen dort, wo das Formular
     *     eine ohne Text anbietet
     * @param mehrzeilig ob das Feld mehrere Zeilen fasst
     * @param lage links, oben, rechts, unten in Zehntausendsteln der Seite, wie sie zu sehen ist. Fehlt bei Word
     *     und wenn nur die Beschriftung zu finden war
     */
    public record Formularfeld(
            int nr,
            int seite,
            Feldart art,
            String beschriftung,
            @Nullable String eingetragen,
            @Nullable Integer laenge,
            List<String> optionen,
            boolean mehrzeilig,
            @Nullable List<Integer> lage) {}

    /**
     * @param wert leer, um das Feld zu leeren. Bei einem Kästchen {@link #ANGEKREUZT}
     * @param option nur bei einer Auswahl: Stelle in {@link Formularfeld#optionen}, sonst -1
     * @param ungeprueft von einem Bild abgelesen. Das Feld bekommt dann eine Farbe
     * @param stelle wohin der Wert kommt, nur bei {@link Formularinhalt#ohneFelder} und bei einer Unterschrift
     * @param bild nur bei einer Unterschrift, die auf das Blatt kommt: ein PNG mit durchsichtigem Grund
     */
    public record Feldeintrag(
            int nr,
            String wert,
            int option,
            boolean ungeprueft,
            @Nullable Stelle stelle,
            byte @Nullable [] bild) {

        public Feldeintrag(int nr, String wert, int option, boolean ungeprueft, @Nullable Stelle stelle) {
            this(nr, wert, option, ungeprueft, stelle, null);
        }

        public Feldeintrag(int nr, String wert, boolean ungeprueft) {
            this(nr, wert, -1, ungeprueft, null);
        }
    }

    /**
     * @param lage wie bei {@link Formularfeld}
     * @param zellen so viele Kästchen hat das Feld, je eines für ein Zeichen, sonst 0
     */
    public record Stelle(int seite, List<Integer> lage, Feldart art, boolean mehrzeilig, int zellen) {}

    /** Der Wert eines Kästchens mit Kreuz. */
    public static final String ANGEKREUZT = "x";

    static final int OPTIONEN_HOECHSTENS = 300;

    static final int FELDER_HOECHSTENS = 500;

    static final int TEXT_HOECHSTENS = 200_000;

    static final int BESCHRIFTUNG_HOECHSTENS = 200;

    /** Mit nur einem Feld ist es eher ein Suchfeld oder ein Knopf als ein Formular. */
    private static final int FELDER_MINDESTENS = 2;

    /** Ob es hier etwas auszufüllen gibt. */
    boolean istFormular() {
        // In einer Liste ist oft schon etwas gewählt, das niemand entschieden hat.
        long leer = felder.stream()
                .filter(feld -> feld.eingetragen() == null || feld.art() != Feldart.TEXT)
                .count();
        return leer >= FELDER_MINDESTENS
                && felder.stream().anyMatch(feld -> feld.art() == Feldart.TEXT && feld.eingetragen() == null);
    }

    /** So steht ein Feld im {@link #text}. Was schon eingetragen ist, steht dort wie jeder andere Text. */
    static String marke(Formularfeld feld) {
        if (feld.art() == Feldart.TEXT && feld.eingetragen() != null) {
            return feld.eingetragen();
        }
        return switch (feld.art()) {
            case TEXT -> marke(feld.nr(), feld.beschriftung());
            case ANKREUZEN -> "[ ]";
            case AUSWAHL -> "[Auswahl]";
            case UNTERSCHRIFT -> "[Unterschrift]";
        };
    }

    private static String marke(int nr, String beschriftung) {
        return beschriftung.isEmpty() ? "[Feld " + nr + "]" : "[Feld " + nr + ": " + beschriftung + "]";
    }

    /** Eine Zeile, in der nichts wie eine Marke aussieht. */
    static String bereinige(String text) {
        String sauber = text.replaceAll("[\\p{Cntrl}\\p{Z}]+", " ")
                .replaceAll("[._…]{3,}", " ")
                .replaceAll(" {2,}", " ")
                .replace('[', '(')
                .replace(']', ')')
                .strip();
        return sauber.length() <= BESCHRIFTUNG_HOECHSTENS ? sauber : sauber.substring(0, BESCHRIFTUNG_HOECHSTENS);
    }

    /** Optionen mit demselben Text bekommen eine Nummer, sonst ließen sie sich nicht auseinanderhalten. */
    static List<String> unterscheidbar(List<String> optionen) {
        List<String> verschiedene = new ArrayList<>();
        for (String option : optionen.subList(0, Math.min(optionen.size(), OPTIONEN_HOECHSTENS))) {
            String sauber = bereinige(option);
            String name = sauber;
            for (int nr = 2; !name.isEmpty() && verschiedene.contains(name); nr++) {
                name = sauber + " (" + nr + ")";
            }
            verschiedene.add(name);
        }
        return verschiedene;
    }

    void schreibe(DataOutputStream ziel) throws IOException {
        ziel.writeBoolean(gesperrt);
        ziel.writeBoolean(unvollstaendig);
        ziel.writeBoolean(ohneFelder);
        ziel.writeBoolean(unsicher);
        ziel.writeInt(felder.size());
        for (Formularfeld feld : felder) {
            ziel.writeInt(feld.nr());
            ziel.writeInt(feld.seite());
            ziel.writeByte(feld.art().ordinal());
            ziel.writeUTF(feld.beschriftung());
            ziel.writeBoolean(feld.eingetragen() != null);
            if (feld.eingetragen() != null) {
                ziel.writeUTF(feld.eingetragen());
            }
            ziel.writeInt(feld.laenge() == null ? -1 : feld.laenge());
            ziel.writeInt(feld.optionen().size());
            for (String option : feld.optionen()) {
                ziel.writeUTF(option);
            }
            ziel.writeBoolean(feld.mehrzeilig());
            ziel.writeBoolean(feld.lage() != null);
            if (feld.lage() != null) {
                for (int kante : feld.lage()) {
                    ziel.writeInt(kante);
                }
            }
        }
        byte[] zeichen = text.getBytes(StandardCharsets.UTF_8);
        ziel.writeInt(zeichen.length);
        ziel.write(zeichen);
    }

    static Formularinhalt lies(DataInputStream quelle) throws IOException {
        boolean gesperrt = quelle.readBoolean();
        boolean unvollstaendig = quelle.readBoolean();
        boolean ohneFelder = quelle.readBoolean();
        boolean unsicher = quelle.readBoolean();
        int anzahl = quelle.readInt();
        List<Formularfeld> felder = new ArrayList<>();
        for (int i = 0; i < anzahl; i++) {
            int nr = quelle.readInt();
            int seite = quelle.readInt();
            Feldart art = Feldart.values()[quelle.readByte()];
            String beschriftung = quelle.readUTF();
            String eingetragen = quelle.readBoolean() ? quelle.readUTF() : null;
            int laenge = quelle.readInt();
            List<String> optionen = new ArrayList<>();
            for (int rest = quelle.readInt(); rest > 0; rest--) {
                optionen.add(quelle.readUTF());
            }
            boolean mehrzeilig = quelle.readBoolean();
            List<Integer> lage = quelle.readBoolean()
                    ? List.of(quelle.readInt(), quelle.readInt(), quelle.readInt(), quelle.readInt())
                    : null;
            felder.add(new Formularfeld(
                    nr, seite, art, beschriftung, eingetragen, laenge < 0 ? null : laenge, optionen, mehrzeilig, lage));
        }
        byte[] zeichen = new byte[quelle.readInt()];
        quelle.readFully(zeichen);
        return new Formularinhalt(
                gesperrt, unvollstaendig, ohneFelder, unsicher, felder, new String(zeichen, StandardCharsets.UTF_8));
    }
}
