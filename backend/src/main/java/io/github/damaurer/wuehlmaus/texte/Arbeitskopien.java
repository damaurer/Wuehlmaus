package io.github.damaurer.wuehlmaus.texte;

import io.github.damaurer.wuehlmaus.ablage.AblageNichtErreichbar;
import io.github.damaurer.wuehlmaus.ablage.Pruefsumme;
import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart.Abschluss;
import io.github.damaurer.wuehlmaus.auftraege.NeuerAuftrag;
import io.github.damaurer.wuehlmaus.dokumente.Dokumentaufnahme;
import io.github.damaurer.wuehlmaus.dokumente.Originale;
import io.github.damaurer.wuehlmaus.dokumente.Originale.Original;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Component;

/** Holt die Datei eines Dokuments zum Lesen auf das Gerät und räumt sie danach weg. */
@Component
class Arbeitskopien {

    @FunctionalInterface
    interface Arbeit {

        /** @param name der eigentliche Name der Datei */
        Abschluss erledige(Path kopie, String name) throws IOException, InterruptedException;
    }

    private static final Duration PAUSE_OHNE_ABLAGE = Duration.ofMinutes(10);

    private final Originale originale;
    private final Dokumentaufnahme aufnahme;
    private final Auftraege auftraege;

    Arbeitskopien(Originale originale, Dokumentaufnahme aufnahme, Auftraege auftraege) {
        this.originale = originale;
        this.aufnahme = aufnahme;
        this.auftraege = auftraege;
    }

    /**
     * Arbeitet mit der ersten Datei, die sich öffnen lässt.
     *
     * @param dateien alle mit demselben Inhalt
     * @param spaeter kommt an die Reihe, wenn die Ablage gerade nicht erreichbar ist
     */
    Abschluss mit(List<Original> dateien, NeuerAuftrag spaeter, Arbeit arbeit)
            throws IOException, InterruptedException {
        for (Original original : dateien) {
            Path kopie = Files.createTempFile("wuehlmaus-text", null);
            try {
                hole(original, kopie);
                String pfad = original.pfad().wert();
                return arbeit.erledige(kopie, pfad.substring(pfad.lastIndexOf('/') + 1));
            } catch (AblageNichtErreichbar e) {
                // Kein Fehler dieses Dokuments. Den Hinweis dazu geben Dateiablage und Bestand.
                return () ->
                        auftraege.stelleEin(spaeter.fruehestensAm(Instant.now().plus(PAUSE_OHNE_ABLAGE)));
            } catch (NoSuchFileException e) {
                // Mit diesem Vermerk fällt sie der Durchsicht auf, wenn sie wieder da ist.
                aufnahme.vermisse(original.id());
            } finally {
                Files.deleteIfExists(kopie);
            }
        }
        return Abschluss.NICHTS;
    }

    private void hole(Original original, Path kopie) throws IOException {
        Pruefsumme gelesen;
        try (InputStream inhalt = originale.oeffne(original);
                OutputStream ziel = Files.newOutputStream(kopie)) {
            gelesen = Pruefsumme.uebertrage(inhalt, ziel);
        }
        if (!gelesen.equals(original.pruefsumme())) {
            // Die Durchsicht bemerkt das auch und nimmt den neuen Inhalt auf.
            throw new IOException("Die Datei hat sich inzwischen geändert");
        }
    }
}
