package io.github.damaurer.wuehlmaus.texte;

import io.github.damaurer.wuehlmaus.texte.ERechnung.Angabe;
import io.github.damaurer.wuehlmaus.texte.ERechnung.Feld;
import io.github.damaurer.wuehlmaus.texte.Erkennung.Wortlage;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Was beim Lesen einer Datei herauskam. Geht als Folge von Bytes vom {@link Leseprogramm} ans Backend.
 *
 * @param mime am Inhalt erkannt, fehlt, wenn niemand hineingesehen hat
 * @param unvollstaendig eine Grenze war erreicht, oder ein Anhang ließ sich nicht lesen
 * @param rechnung fehlt, wenn es keine E-Rechnung ist
 * @param kontoexport fehlt, wenn darin keine Umsätze eines Kontos stehen
 * @param vorschau erste Seite als JPEG, wenn das Format feste Seiten hat
 */
record Lesung(
        Ergebnis ergebnis,
        @Nullable String mime,
        boolean unvollstaendig,
        List<Seite> seiten,
        @Nullable ERechnung rechnung,
        @Nullable Kontoexport kontoexport,
        byte @Nullable [] vorschau) {

    /** Steht kleingeschrieben in der Datenbank. */
    enum Ergebnis {
        GELESEN,
        PASSWORT,
        BESCHAEDIGT,
        /** Ein Format, aus dem sich kein Text lesen lässt. */
        UNBEKANNT,
        ZU_GROSS,
        /** Auch beim zweiten Mal hat es zu lange gedauert oder zu viel Speicher gebraucht. */
        ABGEBROCHEN
    }

    /** Woher der Text einer Seite stammt. Steht kleingeschrieben in der Datenbank. */
    enum Gewinnung {
        /** Aus einer PDF-Datei, deren Seiten Text enthalten */
        TEXTEBENE,
        /** Aus einem Format, das Text statt fertiger Seiten speichert, etwa Word */
        STRUKTUR,
        /** Von einem Bild abgelesen, siehe {@link Erkennung} */
        TEXTERKENNUNG,
        /** Aus einer PDF-Datei, aber ein anderes Programm hat ihn vom Bild der Seite abgelesen */
        TEXTEBENE_SCAN
    }

    /**
     * @param gewinnung fehlt, wenn die Seite ein Bild ohne brauchbaren Text ist. Dann ist der Text leer.
     * @param woerter wo sie auf der Seite stehen, leer bei Formaten ohne feste Seiten
     */
    record Seite(String text, @Nullable Gewinnung gewinnung, List<Wortlage> woerter) {

        static final Seite BILD = new Seite("", null);

        Seite(String text, @Nullable Gewinnung gewinnung) {
            this(text, gewinnung, List.of());
        }
    }

    static Lesung ohneText(Ergebnis ergebnis, @Nullable String mime) {
        return new Lesung(ergebnis, mime, false, List.of(), null, null, null);
    }

    void schreibe(DataOutputStream ziel) throws IOException {
        ziel.writeByte(ergebnis.ordinal());
        schreibe(ziel, mime == null ? null : mime.getBytes(StandardCharsets.UTF_8));
        ziel.writeBoolean(unvollstaendig);
        ziel.writeInt(seiten.size());
        for (Seite seite : seiten) {
            ziel.writeByte(seite.gewinnung() == null ? -1 : seite.gewinnung().ordinal());
            schreibe(ziel, seite.text().getBytes(StandardCharsets.UTF_8));
            Erkennung.schreibe(ziel, seite.woerter());
        }
        schreibe(ziel, rechnung);
        schreibe(ziel, kontoexport);
        schreibe(ziel, vorschau);
        ziel.flush();
    }

    static Lesung lies(DataInputStream quelle) throws IOException {
        Ergebnis ergebnis = Ergebnis.values()[quelle.readByte()];
        byte[] mime = liesBytes(quelle);
        boolean unvollstaendig = quelle.readBoolean();
        int anzahl = quelle.readInt();
        List<Seite> seiten = new ArrayList<>();
        for (int i = 0; i < anzahl; i++) {
            int gewinnung = quelle.readByte();
            String text = new String(liesBytes(quelle), StandardCharsets.UTF_8);
            seiten.add(new Seite(
                    text, gewinnung < 0 ? null : Gewinnung.values()[gewinnung], Erkennung.liesWoerter(quelle)));
        }
        return new Lesung(
                ergebnis,
                mime == null ? null : new String(mime, StandardCharsets.UTF_8),
                unvollstaendig,
                seiten,
                liesRechnung(quelle),
                liesKontoexport(quelle),
                liesBytes(quelle));
    }

    private static void schreibe(DataOutputStream ziel, @Nullable ERechnung rechnung) throws IOException {
        ziel.writeInt(rechnung == null ? 0 : rechnung.seite());
        if (rechnung == null) {
            return;
        }
        ziel.writeUTF(rechnung.format());
        ziel.writeBoolean(rechnung.gutschrift());
        ziel.writeInt(rechnung.angaben().size());
        for (Angabe angabe : rechnung.angaben()) {
            ziel.writeByte(angabe.feld().ordinal());
            schreibe(ziel, angabe.wert().getBytes(StandardCharsets.UTF_8));
            schreibe(ziel, angabe.vergleichswert().getBytes(StandardCharsets.UTF_8));
            ziel.writeInt(angabe.anfang());
            ziel.writeInt(angabe.ende());
        }
    }

    private static @Nullable ERechnung liesRechnung(DataInputStream quelle) throws IOException {
        int seite = quelle.readInt();
        if (seite == 0) {
            return null;
        }
        String format = quelle.readUTF();
        boolean gutschrift = quelle.readBoolean();
        int anzahl = quelle.readInt();
        List<Angabe> angaben = new ArrayList<>();
        for (int i = 0; i < anzahl; i++) {
            angaben.add(new Angabe(
                    Feld.values()[quelle.readByte()],
                    new String(liesBytes(quelle), StandardCharsets.UTF_8),
                    new String(liesBytes(quelle), StandardCharsets.UTF_8),
                    quelle.readInt(),
                    quelle.readInt()));
        }
        return new ERechnung(seite, format, gutschrift, angaben);
    }

    private static void schreibe(DataOutputStream ziel, @Nullable Kontoexport export) throws IOException {
        ziel.writeByte(export == null ? -1 : export.art().ordinal());
        if (export == null) {
            return;
        }
        ziel.writeUTF(export.konto());
        ziel.writeInt(export.zeilen().size());
        for (List<String> zeile : export.zeilen()) {
            ziel.writeInt(zeile.size());
            for (String zelle : zeile) {
                schreibe(ziel, zelle.getBytes(StandardCharsets.UTF_8));
            }
        }
    }

    private static @Nullable Kontoexport liesKontoexport(DataInputStream quelle) throws IOException {
        int art = quelle.readByte();
        if (art < 0) {
            return null;
        }
        String konto = quelle.readUTF();
        int anzahl = quelle.readInt();
        List<List<String>> zeilen = new ArrayList<>();
        for (int i = 0; i < anzahl; i++) {
            int spalten = quelle.readInt();
            List<String> zeile = new ArrayList<>();
            for (int j = 0; j < spalten; j++) {
                zeile.add(new String(liesBytes(quelle), StandardCharsets.UTF_8));
            }
            zeilen.add(zeile);
        }
        return new Kontoexport(Kontoexport.Art.values()[art], konto, zeilen);
    }

    private static void schreibe(DataOutputStream ziel, byte @Nullable [] inhalt) throws IOException {
        ziel.writeInt(inhalt == null ? -1 : inhalt.length);
        if (inhalt != null) {
            ziel.write(inhalt);
        }
    }

    private static byte @Nullable [] liesBytes(DataInputStream quelle) throws IOException {
        int laenge = quelle.readInt();
        if (laenge < 0) {
            return null;
        }
        byte[] inhalt = new byte[laenge];
        quelle.readFully(inhalt);
        return inhalt;
    }
}
