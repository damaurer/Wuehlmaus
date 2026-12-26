package io.github.damaurer.wuehlmaus.versand;

import io.github.damaurer.wuehlmaus.dokumente.Fassungen.Verschickte;
import java.util.UUID;

/** Was ein anderes Modul tut, wenn eine E-Mail mit einer ausgefüllten Fassung verschickt ist. */
public interface Versandfolge {

    /**
     * Läuft mit {@code Zugriff.alsDienst} in der Transaktion, die den Versand vermerkt.
     *
     * @param ich wer sie verschickt hat
     */
    void verschickt(UUID ich, Verschickte fassung);
}
