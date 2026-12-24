package io.github.damaurer.wuehlmaus.einrichtung;

/**
 * Ein Schritt der Einrichtung nach dem ersten Konto. Das Modul, dem die Einstellung gehört, stellt für jede
 * {@link Art} eine Bean bereit.
 */
public interface Einrichtungsschritt {

    /**
     * Alle Schritte in ihrer Reihenfolge. Zu jedem gehört im Frontend ein Eintrag in {@code
     * einrichtung/schritte.ts}, sonst scheitert dort der Build. Die Namen stehen in der Datenbank und bleiben
     * deshalb gleich.
     */
    enum Art {
        GERAET,
        LLM,
        PERSONEN,
        SICHERUNG
    }

    Art art();

    /** Ob alles Nötige eingestellt ist, egal auf welchem Weg. Antwortet sofort. Läuft in {@code Zugriff.alsDienst}. */
    boolean erledigt();

    /** Ob der Verwalter den Schritt auch dann als erledigt bestätigen darf, wenn er nichts einstellt. */
    default boolean ohneEinstellung() {
        return false;
    }
}
