package io.github.damaurer.wuehlmaus.ablage;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Bringt Dateien aus dem Ordner mit vorhandenen Dokumenten in die eigene Ablage und wieder zurück. Das ist die
 * einzige Stelle, die in diesem Ordner etwas ändert, und nur nach einer Freigabe.
 *
 * <p>Beide Ordner liegen meist auf verschiedenen Datenträgern. Deshalb entsteht immer erst eine geprüfte Kopie,
 * danach verschwindet das Original. Leere Ordner bleiben stehen.
 */
@Component
public class Bestandsumzug {

    /**
     * Liegt im Bestand, solange Dateien daraus umgezogen sind. Fehlt es, ist womöglich ein anderer Ordner
     * eingehängt, und Zurückgelegtes landete am falschen Ort.
     */
    static final String KENNZEICHEN = Ablagepfad.EIGENE + "bestand";

    private final Bestandsordner bestand;
    private final Dateiablage dateiablage;

    Bestandsumzug(Bestandsordner bestand, Dateiablage dateiablage) {
        this.bestand = bestand;
        this.dateiablage = dateiablage;
    }

    /**
     * Vor jedem Schub aufzurufen.
     *
     * @param kennung bleibt immer gleich
     * @param erster legt das Kennzeichen an, wenn es fehlt. Danach heißt das Fehlen, dass es ein anderer Ordner ist
     * @return {@code false}, wenn der Bestand ein Teil der eigenen Ablage ist. Dann darf nichts umziehen
     * @throws AccessDeniedException wenn die Wühlmaus dort nicht schreiben darf
     */
    public boolean beginne(UUID kennung, boolean erster) throws IOException {
        Path wurzel = wurzel();
        bestand.pruefeErreichbar();
        if (!Files.isWritable(wurzel)) {
            throw new AccessDeniedException(wurzel.toString());
        }
        if (!OrdnerAblage.liesKennzeichen(wurzel, KENNZEICHEN).equals(Optional.of(kennung.toString()))) {
            if (!erster) {
                throw new AblageNichtErreichbar("Im Ordner mit den vorhandenen Dokumenten fehlt das Kennzeichen.");
            }
            Files.writeString(wurzel.resolve(KENNZEICHEN), kennung + "\n");
        }
        Path ablage = dateiablage.ordner().wurzel;
        for (Path ordner : List.of(
                ablage,
                ablage.resolve("Eingang"),
                ablage.resolve("Intern"),
                ablage.resolve("Archiv"),
                ablage.resolve("Beschränkt"),
                ablage.resolve("Duplikate"))) {
            if (Files.exists(ordner.resolve(KENNZEICHEN))) {
                Files.delete(wurzel.resolve(KENNZEICHEN));
                return false;
            }
        }
        return true;
    }

    /** Wenn alles wieder dort liegt. Danach ist der Ordner so, wie er vor {@link #beginne} war. */
    public void beende() throws IOException {
        Files.deleteIfExists(wurzel().resolve(KENNZEICHEN));
    }

    /**
     * Bringt die Datei an ihren neuen Ort, auch wenn ein früherer Versuch irgendwo dazwischen abgebrochen ist.
     * Vor dem ersten muss das Ziel frei gewesen sein.
     *
     * <p>Bleibt die Datei nach einem Fehler, wo sie war, gibt es sie am Ziel nicht. Nur wenn einer der Ordner
     * plötzlich fehlt, kann sie an beiden Orten liegen.
     *
     * @param kennung wie bei {@link #beginne}
     * @param zurueck aus der eigenen Ablage in den Bestand, sonst umgekehrt
     * @throws FileAlreadyExistsException wenn am Ziel etwas anderes liegt
     * @throws InhaltGeaendert wenn die Datei nicht mehr diesen Inhalt hat
     * @throws NoSuchFileException wenn es sie an keinem der beiden Orte gibt
     * @throws AccessDeniedException wenn sie sich von ihrem Ort nicht entfernen lässt
     */
    public void verlagere(UUID kennung, boolean zurueck, Ablagepfad von, Ablagepfad nach, Pruefsumme inhalt)
            throws IOException {
        OrdnerAblage alt = new OrdnerAblage(wurzel(), kennung, true, KENNZEICHEN);
        OrdnerAblage eigene = dateiablage.ordner();
        OrdnerAblage hier = zurueck ? eigene : alt;
        OrdnerAblage dort = zurueck ? alt : eigene;
        if (!zurueck) {
            pruefeFremd(alt, von);
        }
        hier.erreichbar(() -> dort.erreichbar(() -> {
            uebergib(hier, von, dort, nach, inhalt);
            return null;
        }));
    }

    private static void uebergib(
            OrdnerAblage hier, Ablagepfad von, OrdnerAblage dort, Ablagepfad nach, Pruefsumme inhalt)
            throws IOException {
        boolean schonDa = dort.gibtEs(nach);
        if (schonDa && !dort.pruefsumme(nach).equals(inhalt)) {
            if (dort.angaben(nach).groesse() > 0) {
                throw new FileAlreadyExistsException(nach.wert());
            }
            dort.entferne(nach); // der Platzhalter eines abgebrochenen Versuchs
            schonDa = false;
        }
        if (!schonDa) {
            Path quelle = hier.findeDatei(von);
            if (!Files.isWritable(quelle.getParent())) {
                throw new AccessDeniedException(von.wert());
            }
            dort.kopiereAus(hier, von, nach, inhalt);
            if (!dort.pruefsumme(nach).equals(inhalt)) {
                dort.entferne(nach);
                throw new IOException("Die Kopie stimmt nicht überein, die Quelle bleibt stehen");
            }
        }
        // Hat die Quelle inzwischen anderen Inhalt, ist sie eine neue Datei.
        if (hier.gibtEs(von) && hier.pruefsumme(von).equals(inhalt)) {
            try {
                hier.entferne(von);
            } catch (IOException e) {
                if (hier.gibtEs(von) && hier.pruefsumme(von).equals(inhalt)) {
                    dort.entferne(nach);
                }
                throw e;
            }
        }
    }

    /** Die eigene Ablage kann in einem Unterordner des Bestands liegen. Daraus zieht nichts um. */
    private static void pruefeFremd(OrdnerAblage alt, Ablagepfad datei) throws IOException {
        Path ordner = alt.finde(datei).getParent();
        while (ordner != null && ordner.startsWith(alt.wurzel)) {
            if (Files.exists(ordner.resolve(OrdnerAblage.KENNZEICHEN))) {
                throw new AccessDeniedException(datei.wert());
            }
            ordner = ordner.getParent();
        }
    }

    private Path wurzel() throws AblageNichtErreichbar {
        return bestand.wurzel()
                .orElseThrow(() -> new AblageNichtErreichbar("Der Ordner mit den vorhandenen Dokumenten fehlt."));
    }
}
