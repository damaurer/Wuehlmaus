package io.github.damaurer.wuehlmaus.aktionen;

import java.util.UUID;

/**
 * Eine Änderung, die nur über eine Bestätigungskarte geschieht. Jede Bean dieses Typs wird von selbst
 * gefunden.
 *
 * <p>Beide Methoden laufen mit {@code Zugriff.alsDienst} in der Transaktion, die auch den Zustand der Karte
 * ändert. Der Zeilenschutz hilft hier nicht: Sie prüfen selbst, ob die Person das jetzt noch darf und ob
 * alles noch so ist, wie die Karte es zeigt. Sonst werfen sie {@link
 * io.github.damaurer.wuehlmaus.api.NichtGefunden} oder {@link io.github.damaurer.wuehlmaus.api.Abgelehnt}, und
 * nichts geschieht.
 *
 * @param <A> was zum Ausführen und zum Zurücknehmen nötig ist, also auch der Stand davor. Ein Record, er
 *     steht als JSON in der Datenbank
 */
public interface Aktionsart<A> {

    /** Steht in der Datenbank und darf sich deshalb nicht mehr ändern. */
    String name();

    Class<A> angaben();

    void fuehreAus(UUID ich, A angaben);

    /** Stellt den Stand vor {@link #fuehreAus} wieder her. */
    void nimmZurueck(UUID ich, A angaben);
}
