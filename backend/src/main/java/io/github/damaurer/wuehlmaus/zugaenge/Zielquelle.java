package io.github.damaurer.wuehlmaus.zugaenge;

import java.util.List;

/**
 * Nennt die Ziele, die ein Modul gerade eingestellt hat.
 *
 * <p>Eine Bean davon genügt, damit das Backend dorthin kommt. Ändert sich etwas, ruft das Modul nach
 * dem Ende der Transaktion {@link Ausgang#aktualisiere()} auf.
 */
public interface Zielquelle {

    /** Läuft in {@code Zugriff.alsDienst}. */
    List<Ziel> ziele();
}
