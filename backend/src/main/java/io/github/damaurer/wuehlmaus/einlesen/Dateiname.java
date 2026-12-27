package io.github.damaurer.wuehlmaus.einlesen;

import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import java.util.Locale;
import java.util.Set;

/** Was der Name einer Datei oder eines Ordners verrät. */
public final class Dateiname {

    private static final Set<String> VON_SYSTEMEN = Set.of(
            "thumbs.db",
            "desktop.ini",
            "@eadir",
            "@recycle",
            "@recently-snapshot",
            "#recycle",
            "#snapshot",
            "$recycle.bin",
            "system volume information",
            "lost+found");

    private static final Set<String> UNFERTIG = Set.of("part", "partial", "crdownload", "tmp");

    private Dateiname() {}

    static String von(Ablagepfad pfad) {
        return pfad.wert().substring(pfad.wert().lastIndexOf('/') + 1);
    }

    /** Der Name ohne Endung. Den richtigen Titel bestimmt später der Inhalt. */
    static String titel(Ablagepfad pfad) {
        String name = von(pfad);
        int punkt = name.lastIndexOf('.');
        return punkt > 0 ? name.substring(0, punkt) : name;
    }

    /** Verstecktes, Papierkörbe und Hilfsdateien von Systemen, Sperrdateien von Office und halbe Downloads. */
    static boolean uebergehen(Ablagepfad pfad) {
        return uebergehen(von(pfad));
    }

    /** Dasselbe für einen Namen, der von woanders kommt. */
    public static boolean uebergehen(String dateiname) {
        String name = dateiname.toLowerCase(Locale.ROOT);
        return ordnerUebergehen(dateiname)
                || name.startsWith("~$")
                || UNFERTIG.contains(name.substring(name.lastIndexOf('.') + 1));
    }

    /** Ein Ordner namens „tmp“ ist dagegen keine halbe Datei. */
    public static boolean ordnerUebergehen(String ordnername) {
        return ordnername.startsWith(".") || VON_SYSTEMEN.contains(ordnername.toLowerCase(Locale.ROOT));
    }
}
