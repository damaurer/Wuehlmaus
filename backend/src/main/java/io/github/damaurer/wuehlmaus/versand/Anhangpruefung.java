package io.github.damaurer.wuehlmaus.versand;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import java.util.List;
import java.util.UUID;

/** Was ein anderes Modul zu einer ausgefüllten Fassung im Anhang zu sagen hat, bevor sie hinausgeht. */
public interface Anhangpruefung {

    /**
     * Läuft mit {@code Zugriff.alsPerson} beim Speichern der Karte und noch einmal bei der Bestätigung. Ohne neuen Grund
     * muss dasselbe herauskommen, sonst verlangt die App jedes Mal eine neue Bestätigung.
     *
     * @param dokument das Original der Fassung
     * @param entwurf die Fassung entstand für diese E-Mail und liegt noch nicht beim Original
     * @return was über „Senden“ steht
     */
    List<Text> warnungen(UUID ich, String empfaenger, Dokument dokument, boolean entwurf);
}
