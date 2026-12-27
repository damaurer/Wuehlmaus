package io.github.damaurer.wuehlmaus.hochladen;

import io.github.damaurer.wuehlmaus.dokumente.Namen;
import io.github.damaurer.wuehlmaus.einlesen.Dateiname;
import java.io.File;
import java.util.Arrays;
import java.util.List;

/**
 * Name einer fremden Datei samt den Ordnern davor, aus dem Browser oder einem Archiv. Wohin die Datei kommt,
 * bestimmt er nie: Von ihm bleibt nur der letzte Teil, und auch der nur bereinigt.
 */
final class Pfadname {

    private static final int HOECHSTENS = 200;

    /** Darin legt macOS in Archiven Zusatzangaben zu jeder Datei ab. */
    private static final String VON_MACOS = "__MACOSX";

    private Pfadname() {}

    /** Ohne Zeichen, die sich nicht speichern lassen oder den Namen anders aussehen lassen. */
    static String zumAnzeigen(String pfad) {
        String sauber = pfad.replaceAll("[\\p{Cc}\\p{Cf}\\p{Cs}\\p{Co}\\p{Cn}]", "");
        int zeichen = sauber.codePointCount(0, sauber.length());
        return zeichen <= Hochladungen.NAME_HOECHSTENS
                ? sauber
                : "…" + sauber.substring(sauber.offsetByCodePoints(0, zeichen - Hochladungen.NAME_HOECHSTENS));
    }

    /** Auch, wenn sie in einem versteckten Ordner liegt. */
    static boolean istHilfsdatei(String pfad) {
        List<String> teile = teile(pfad);
        return !teile.isEmpty()
                && (Dateiname.uebergehen(teile.getLast())
                        || teile.stream()
                                .limit(teile.size() - 1L)
                                .anyMatch(ordner -> ordner.equals(VON_MACOS) || Dateiname.ordnerUebergehen(ordner)));
    }

    /** So darf sie in der Ablage heißen. */
    static String datei(String pfad) {
        List<String> teile = teile(pfad);
        String bereinigt =
                Namen.bereinigter(teile.isEmpty() ? "" : teile.getLast()).replaceAll("\\.{2,}", ".");
        int zuViel = bereinigt.codePointCount(0, bereinigt.length()) - HOECHSTENS;
        // Der Name kommt von Fremden. Das hier hält auch dann noch, wenn sich das Bereinigen einmal ändert.
        String name = new File(zuViel <= 0 ? bereinigt : bereinigt.substring(bereinigt.offsetByCodePoints(0, zuViel)))
                .getName();
        if (name.contains("..")) {
            throw new IllegalStateException("Dieser Name führt aus dem Ordner hinaus");
        }
        return name;
    }

    static boolean istArchiv(String pfad) {
        return Namen.endung(datei(pfad)).equals("zip");
    }

    /** Vorläufig, den richtigen Titel bestimmt der Inhalt. */
    static String titel(String datei) {
        int punkt = datei.lastIndexOf('.');
        return punkt > 0 ? datei.substring(0, punkt) : datei;
    }

    private static List<String> teile(String pfad) {
        return Arrays.stream(pfad.split("[/\\\\]"))
                .filter(teil -> !teil.isBlank() && !teil.equals(".") && !teil.equals(".."))
                .toList();
    }
}
