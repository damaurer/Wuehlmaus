package io.github.damaurer.wuehlmaus.dokumente;

import java.nio.charset.StandardCharsets;
import java.text.BreakIterator;
import java.text.Normalizer;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;

/** Namen für Ordner und Dateien im Archiv, die unter Linux, Windows und macOS gleichermaßen gehen. */
public final class Namen {

    /**
     * Gemessen in Byte, denn danach rechnet Linux. Unter Windows darf der ganze Pfad höchstens 260 Zeichen
     * haben: Mit drei Ordnern bleiben die hier darunter.
     */
    static final int DATEI_HOECHSTENS = 140;

    static final int ORDNER_HOECHSTENS = 40;
    private static final int ABSENDER_HOECHSTENS = 50;

    /** „ (999)“ */
    private static final int NUMMER_HOECHSTENS = 6;

    private static final String OHNE_NAMEN = "Dokument";

    /** Unter Windows Namen von Geräten, auch mit Endung. */
    private static final Pattern GERAET = Pattern.compile(
            "(con|prn|aux|nul|conin\\$|conout\\$|(com|lpt)[0-9¹²³])( *\\..*)?", Pattern.CASE_INSENSITIVE);

    private static final Pattern ENDUNG = Pattern.compile(".+\\.([A-Za-z0-9]{1,10})");

    private Namen() {}

    /**
     * Zum Beispiel „2025-08-14 Finanzamt Musterhausen - Einkommensteuerbescheid.pdf“. Was fehlt, entfällt.
     *
     * @param endung ohne Punkt, leer für keine, siehe {@link #endung}
     * @param belegt Namen, die es im Ordner schon gibt. Ist der Name darunter, bekommt er eine Nummer
     */
    public static String datei(
            @Nullable LocalDate datum,
            @Nullable String absender,
            String titel,
            String endung,
            Collection<String> belegt) {
        return datei(datum, absender, titel, "", endung, belegt);
    }

    /** @param zusatz steht hinter dem Titel und bleibt auch bei langen Namen ganz */
    static String datei(
            @Nullable LocalDate datum,
            @Nullable String absender,
            String titel,
            String zusatz,
            String endung,
            Collection<String> belegt) {
        String von = absender == null ? "" : kuerze(bereinige(absender), ABSENDER_HOECHSTENS);
        String was = bereinige(titel);
        String name = (datum == null ? "" : datum + " ")
                + (von.isEmpty() ? "" : von + " - ")
                + (was.isEmpty() ? OHNE_NAMEN : was);
        String ende = endung.isEmpty() ? "" : "." + endung;
        if (!zusatz.isEmpty()) {
            name = kuerze(name, DATEI_HOECHSTENS - 1 - NUMMER_HOECHSTENS - laenge(zusatz) - laenge(ende)) + zusatz;
        }
        return freier(name, ende, DATEI_HOECHSTENS, belegt);
    }

    /** Der bisherige Name. Er bekommt nur eine Nummer, wenn es ihn schon gibt, und wird höchstens kürzer. */
    static String bisheriger(String name, Collection<String> belegt) {
        var treffer = ENDUNG.matcher(name);
        String endung = treffer.matches() ? "." + treffer.group(1) : "";
        return freier(name.substring(0, name.length() - endung.length()), endung, DATEI_HOECHSTENS, belegt);
    }

    /**
     * Ein fremder Name, etwa von einem Anhang, ohne alles, was in einem Dateinamen nicht geht.
     *
     * @return nie leer, die Endung bleibt
     */
    public static String bereinigter(String name) {
        var treffer = ENDUNG.matcher(name.strip());
        String endung = treffer.matches() ? "." + treffer.group(1) : "";
        String rest = bereinige(name.strip().substring(0, name.strip().length() - endung.length()));
        return (rest.isEmpty() ? OHNE_NAMEN : rest) + endung;
    }

    /** Ob Windows und macOS beide Namen für denselben halten. */
    static boolean gleich(String einer, String anderer) {
        return vergleichbar(einer).equals(vergleichbar(anderer));
    }

    /** @param belegt Namen, die es an dieser Stelle schon gibt */
    public static String ordner(String name, Collection<String> belegt) {
        String bereinigt = bereinige(name);
        return freier(bereinigt.isEmpty() ? "Ohne Namen" : bereinigt, "", ORDNER_HOECHSTENS, belegt);
    }

    /** Die Endung einer Datei in Kleinbuchstaben und ohne Punkt, leer, wenn sie keine brauchbare hat. */
    public static String endung(String dateiname) {
        var treffer = ENDUNG.matcher(dateiname);
        return treffer.matches() ? treffer.group(1).toLowerCase(Locale.ROOT) : "";
    }

    private static String freier(String name, String endung, int hoechstens, Collection<String> belegt) {
        Set<String> vergeben = belegt.stream().map(Namen::vergleichbar).collect(Collectors.toSet());
        return IntStream.iterate(1, nummer -> nummer + 1)
                .mapToObj(nummer -> (nummer == 1 ? "" : " (" + nummer + ")") + endung)
                .map(ende -> ohneGeraet(kuerze(name, hoechstens - 1 - laenge(ende))) + ende)
                .filter(kandidat -> !vergeben.contains(vergleichbar(kandidat)))
                .findFirst()
                .orElseThrow();
    }

    /** Windows und macOS halten Namen für gleich, die sich nur darin unterscheiden. */
    private static String vergleichbar(String name) {
        return Normalizer.normalize(name, Normalizer.Form.NFC)
                .toUpperCase(Locale.ROOT)
                .toLowerCase(Locale.ROOT);
    }

    private static String bereinige(String text) {
        String name = Normalizer.normalize(text, Normalizer.Form.NFC)
                // Unsichtbares kann einen Namen anders aussehen lassen, als er ist.
                .replaceAll("[\\p{Cf}\\p{Cs}\\p{Co}\\p{Cn}]", "")
                .replaceAll(":(?=\\s|$)", "")
                .replaceAll("[/\\\\|:]", "-")
                .replaceAll("[\\p{Cc}\\p{Z}*?\"<>]+", " ")
                // So beginnen versteckte Dateien und Hilfsordner von Systemen.
                .replaceAll("^[ .~$@#-]+", "");
        return ohneEnde(name);
    }

    /** Windows entfernt Punkte und Leerzeichen am Ende stillschweigend. */
    private static String ohneEnde(String name) {
        return name.replaceAll("[ .]+$", "");
    }

    private static String ohneGeraet(String name) {
        return GERAET.matcher(name).matches() ? "_" + name : name;
    }

    /** Möglichst nach einem ganzen Wort und nie mitten in einem Zeichen. */
    private static String kuerze(String name, int hoechstens) {
        if (laenge(name) <= hoechstens) {
            return ohneEnde(name);
        }
        BreakIterator zeichen = BreakIterator.getCharacterInstance(Locale.ROOT);
        zeichen.setText(name);
        int ende = 0;
        for (int naechstes = zeichen.next();
                naechstes != BreakIterator.DONE && laenge(name.substring(0, naechstes)) <= hoechstens;
                naechstes = zeichen.next()) {
            ende = naechstes;
        }
        int wortende = name.lastIndexOf(' ', ende);
        return ohneEnde(name.substring(0, wortende > ende / 2 ? wortende : ende));
    }

    private static int laenge(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }
}
