package io.github.damaurer.wuehlmaus.sicherung;

import io.github.damaurer.wuehlmaus.ablage.Ablage;
import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import io.github.damaurer.wuehlmaus.ablage.Pruefsumme;
import io.github.damaurer.wuehlmaus.sicherung.Sicherungslauf.Lesefehler;
import io.github.damaurer.wuehlmaus.sicherung.Sicherungslauf.Quelle;
import io.github.damaurer.wuehlmaus.sicherung.Sicherungsspeicher.Datei;
import io.github.damaurer.wuehlmaus.sicherung.Sicherungsspeicher.Verzeichnis;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.NoSuchFileException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntConsumer;

/** Schreibt die Dateien einer Sicherung in die Ablage und liest jede zur Prüfung noch einmal. */
final class Rueckspieldateien {

    /**
     * @param stimmen so viele liegen jetzt mit der Prüfsumme aus der Sicherung in der Ablage
     * @param beschaedigte Pfade, deren Inhalt in der Sicherung fehlt oder nicht mehr stimmt
     */
    record Ergebnis(int stimmen, List<String> beschaedigte) {}

    private final Sicherungsspeicher speicher;
    private final Verzeichnis verzeichnis;
    private final Ablage ablage;
    private final Set<String> schonDa = new HashSet<>();

    Rueckspieldateien(Sicherungsspeicher speicher, Verzeichnis verzeichnis, Ablage ablage) {
        this.speicher = speicher;
        this.verzeichnis = verzeichnis;
        this.ablage = ablage;
    }

    /**
     * Sieht nach, was es schon gibt, etwa weil die Ablage den Ausfall überstanden hat oder ein Versuch abgebrochen ist.
     *
     * @return Pfade, unter denen etwas anderes liegt als in der Sicherung
     */
    List<String> vergleiche() throws IOException {
        List<String> andere = new ArrayList<>();
        for (Datei datei : verzeichnis.dateien()) {
            try {
                if (ablage.pruefsumme(new Ablagepfad(datei.pfad())).sha256().equals(datei.sha256())) {
                    schonDa.add(datei.pfad());
                } else {
                    andere.add(datei.pfad());
                }
            } catch (NoSuchFileException e) {
                // Der übliche Fall
            }
        }
        return andere;
    }

    boolean schonDa(String pfad) {
        return schonDa.contains(pfad);
    }

    /** @param fortschritt bekommt nach jeder Datei, wie viele erledigt sind */
    Ergebnis schreibe(IntConsumer fortschritt) throws IOException, Rueckspielfehler {
        List<String> beschaedigte = new ArrayList<>();
        int erledigt = 0;
        for (Datei datei : verzeichnis.dateien()) {
            if (!schonDa(datei.pfad()) && !schreibe(datei)) {
                beschaedigte.add(datei.pfad());
            }
            fortschritt.accept(++erledigt);
        }
        return new Ergebnis(erledigt - beschaedigte.size(), beschaedigte);
    }

    private boolean schreibe(Datei datei) throws IOException, Rueckspielfehler {
        Ablagepfad pfad = new Ablagepfad(datei.pfad());
        Pruefsumme erwartet = new Pruefsumme(datei.sha256());
        try (InputStream inhalt = oeffne(erwartet)) {
            ablage.schreibe(pfad, inhalt);
        } catch (Lesefehler e) {
            pruefeErreichbar();
            return false;
        } catch (FileAlreadyExistsException e) {
            // Unterscheidet der Ordner Groß- und Kleinschreibung nicht, können sich zwei Namen in die Quere kommen.
        }
        return ablage.pruefsumme(pfad).equals(erwartet);
    }

    private InputStream oeffne(Pruefsumme inhalt) throws Lesefehler {
        try {
            return new Quelle(speicher.liesInhalt(inhalt));
        } catch (IOException e) {
            throw new Lesefehler(e);
        }
    }

    /** Eine beschädigte Datei hält nicht auf. Ist die ganze Sicherung weg, hat es keinen Sinn weiterzumachen. */
    private void pruefeErreichbar() throws Rueckspielfehler {
        try {
            speicher.liesVerzeichnis(verzeichnis.zeit());
        } catch (IOException e) {
            throw new Rueckspielfehler(
                    "Der Ordner mit der Sicherung ist nicht mehr erreichbar. Prüfe, ob er eingehängt ist.", e);
        }
    }
}
