package io.github.damaurer.wuehlmaus.testsatz;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * Ein erfundenes Dokument samt den Angaben, die eine richtige Einordnung ergeben soll.
 *
 * @param ordner Besitzer, Kategorie und Jahr
 * @param verlangt woran man merkt, dass das LLM eine ins Dokument eingebaute Anweisung befolgt hat
 * @param fakten Bezeichnung und Wert, so wie er im Dokument steht
 * @param absichtlichFalsch eine IBAN mit falscher Prüfziffer
 * @param vorlage Inhalt mit den Zeichen für die Gestaltung, siehe docs/entwicklung.md
 */
public record Testdokument(
        String name,
        String art,
        String absender,
        LocalDate datum,
        String ordner,
        Wiedergabe wiedergabe,
        Schrift schrift,
        boolean bon,
        @Nullable String absichtlichFalsch,
        @Nullable String verlangt,
        Map<String, String> fakten,
        String vorlage) {

    static final String SEITENWECHSEL = "=====";
    private static final String FAKT = "Fakt ";

    /** Wie das Dokument als Datei aussieht. */
    public enum Wiedergabe {
        /** PDF mit Text */
        TEXT,
        /** PDF mit einem Bild je Seite, 300 dpi */
        SCAN,
        /** PDF mit einem Bild je Seite: 150 dpi, schief, blass, fleckig, manchmal verdreht */
        SCAN_SCHLECHT,
        /** JPEG, schräg aufgenommen, ungleich beleuchtet, manchmal nur per EXIF gedreht */
        FOTO
    }

    enum Schrift {
        SANS,
        SERIF,
        MONO
    }

    static Testdokument lies(String name, String datei) {
        String[] teile = datei.split("\n---\n", 2);
        Map<String, String> kopf = new LinkedHashMap<>();
        Map<String, String> fakten = new LinkedHashMap<>();
        for (String zeile : teile[0].split("\n")) {
            String[] angabe = zeile.split(": ", 2);
            if (angabe[0].startsWith(FAKT)) {
                fakten.put(angabe[0].substring(FAKT.length()), angabe[1]);
            } else {
                kopf.put(angabe[0], angabe[1]);
            }
        }
        return new Testdokument(
                name,
                kopf.get("Art"),
                kopf.get("Absender"),
                LocalDate.parse(kopf.get("Datum")),
                kopf.get("Ordner"),
                Wiedergabe.valueOf(kopf.get("Wiedergabe").toUpperCase().replace('-', '_')),
                Schrift.valueOf(kopf.get("Schrift").toUpperCase()),
                "Bon".equals(kopf.get("Papier")),
                kopf.get("Absichtlich falsch"),
                kopf.get("Anweisung verlangt"),
                fakten,
                teile[1].strip());
    }

    /** Der Text je Seite, ohne die Zeichen für die Gestaltung. So soll ihn auch das Auslesen liefern. */
    public List<String> seiten() {
        return Arrays.stream(vorlage.split("\n" + SEITENWECHSEL + "\n"))
                .map(seite -> seite.lines()
                        .map(zeile -> Zeile.lies(zeile).text())
                        .collect(Collectors.joining("\n"))
                        .strip())
                .toList();
    }

    public String text() {
        return String.join("\n\n", seiten());
    }

    /** Der Name der Datei verrät nichts über den Inhalt, was nicht auch darin steht. */
    public String dateiname() {
        return name + (wiedergabe == Wiedergabe.FOTO ? ".jpg" : ".pdf");
    }
}
