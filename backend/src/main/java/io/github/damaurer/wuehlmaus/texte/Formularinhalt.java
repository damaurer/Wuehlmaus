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
 * @param felder in der Reihenfolge, in der man sie liest, die Nummern beginnen bei 1
 * @param text der ganze Text, mit einer Marke an der Stelle jedes Feldes, siehe {@link #marke}
 */
public record Formularinhalt(boolean gesperrt, boolean unvollstaendig, List<Formularfeld> felder, String text) {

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
     * @param eingetragen was schon darin steht. Fehlt bei leeren Feldern
     * @param laenge so viele Zeichen passen hinein. Fehlt, wenn es keine Grenze gibt
     */
    public record Formularfeld(
            int nr,
            int seite,
            Feldart art,
            String beschriftung,
            @Nullable String eingetragen,
            @Nullable Integer laenge) {}

    /** @param ungeprueft von einem Bild abgelesen. Das Feld bekommt dann eine Farbe */
    public record Feldeintrag(int nr, String wert, boolean ungeprueft) {}

    static final int FELDER_HOECHSTENS = 500;

    static final int TEXT_HOECHSTENS = 200_000;

    static final int BESCHRIFTUNG_HOECHSTENS = 200;

    /** Mit nur einem Feld ist es eher ein Suchfeld oder ein Knopf als ein Formular. */
    private static final int FELDER_MINDESTENS = 2;

    /** Ob es hier etwas auszufüllen gibt. */
    boolean istFormular() {
        long leer = felder.stream().filter(feld -> feld.eingetragen() == null).count();
        return leer >= FELDER_MINDESTENS
                && felder.stream().anyMatch(feld -> feld.art() == Feldart.TEXT && feld.eingetragen() == null);
    }

    /** So steht ein Feld im {@link #text}. Was schon eingetragen ist, steht dort wie jeder andere Text. */
    static String marke(Formularfeld feld) {
        if (feld.eingetragen() != null) {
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

    void schreibe(DataOutputStream ziel) throws IOException {
        ziel.writeBoolean(gesperrt);
        ziel.writeBoolean(unvollstaendig);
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
        }
        byte[] zeichen = text.getBytes(StandardCharsets.UTF_8);
        ziel.writeInt(zeichen.length);
        ziel.write(zeichen);
    }

    static Formularinhalt lies(DataInputStream quelle) throws IOException {
        boolean gesperrt = quelle.readBoolean();
        boolean unvollstaendig = quelle.readBoolean();
        int anzahl = quelle.readInt();
        List<Formularfeld> felder = new ArrayList<>();
        for (int i = 0; i < anzahl; i++) {
            int nr = quelle.readInt();
            int seite = quelle.readInt();
            Feldart art = Feldart.values()[quelle.readByte()];
            String beschriftung = quelle.readUTF();
            String eingetragen = quelle.readBoolean() ? quelle.readUTF() : null;
            int laenge = quelle.readInt();
            felder.add(new Formularfeld(nr, seite, art, beschriftung, eingetragen, laenge < 0 ? null : laenge));
        }
        byte[] zeichen = new byte[quelle.readInt()];
        quelle.readFully(zeichen);
        return new Formularinhalt(gesperrt, unvollstaendig, felder, new String(zeichen, StandardCharsets.UTF_8));
    }
}
