package io.github.damaurer.wuehlmaus.ablage;

import java.util.List;

/**
 * Ort in der Ablage, von ihrem obersten Ordner aus, mit {@code /} zwischen den Teilen. Führt nie aus
 * der Ablage hinaus. Der oberste Ordner selbst ist der leere Pfad.
 */
public record Ablagepfad(String wert) {

    public static final Ablagepfad WURZEL = new Ablagepfad("");

    /** So beginnen Dateien, die die Wühlmaus für sich selbst anlegt. Von außen sind sie nicht erreichbar. */
    static final String EIGENE = ".wuehlmaus-";

    public Ablagepfad {
        if (!wert.isEmpty()) {
            for (String teil : wert.split("/", -1)) {
                if (teil.isEmpty()
                        || teil.equals(".")
                        || teil.equals("..")
                        || teil.indexOf('\0') >= 0
                        || teil.startsWith(EIGENE)) {
                    throw new IllegalArgumentException("Kein gültiger Pfad in der Ablage");
                }
            }
        }
    }

    public Ablagepfad mit(String name) {
        if (name.indexOf('/') >= 0) {
            throw new IllegalArgumentException("Ein Name enthält keinen Schrägstrich");
        }
        return new Ablagepfad(istWurzel() ? name : wert + "/" + name);
    }

    public boolean istWurzel() {
        return wert.isEmpty();
    }

    List<String> teile() {
        return istWurzel() ? List.of() : List.of(wert.split("/"));
    }

    @Override
    public String toString() {
        return wert;
    }
}
