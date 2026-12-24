package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.api.Text;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Eine Art von Änderung an Dokumenten, so wie sie im Verlauf steht. Jede Bean dieses Typs wird von selbst
 * gefunden. Eingetragen wird mit {@link Protokoll}.
 *
 * @param <S> der Stand vor und nach der Änderung. Ein Record, er steht als JSON in der Datenbank
 */
public interface Verlaufsart<S> {

    /**
     * @param person wer es war, fehlt, wenn es von selbst geschah
     * @param vorher fehlt, wenn es davor nichts gab, und bei Einträgen aus der Zeit vor dem Verlauf
     */
    record Eintrag<S>(
            UUID id,
            UUID dokument,
            @Nullable UUID person,
            @Nullable UUID vorgang,
            @Nullable S vorher,
            S nachher) {}

    /** @param voruebergehend gleich geht es vielleicht */
    record Hindernis(Text grund, boolean voruebergehend) {

        public Hindernis(Text grund) {
            this(grund, false);
        }

        public static Hindernis zuAlt() {
            return new Hindernis(Text.von("verlauf.grund.alt"));
        }

        public static Hindernis inzwischenAnders() {
            return new Hindernis(Text.von("verlauf.grund.anders"));
        }
    }

    /** Steht in der Datenbank und darf sich deshalb nicht mehr ändern. */
    String art();

    Class<S> stand();

    /**
     * Was geschah, ohne die Person und den Titel des Dokuments. Läuft in {@code Zugriff.alsPerson}.
     *
     * @return {@code null}, wenn die Person davon nichts wissen darf, obwohl sie das Dokument sieht. Der Eintrag
     *     fehlt dann
     */
    @Nullable
    Text text(Eintrag<S> eintrag);

    /**
     * Was sich geändert hat, zum Beispiel der Titel. Einträge zum selben Gegenstand eines Dokuments bauen
     * aufeinander auf und lassen sich nur vom neuesten an zurücknehmen.
     *
     * @return {@code null}, wenn auf dem Eintrag nichts aufbaut
     */
    default @Nullable String gegenstand(Eintrag<S> eintrag) {
        return null;
    }

    /** Nur dann werden {@link #hindernis} und {@link #nimmZurueck} gebraucht. */
    default boolean ruecknehmbar() {
        return false;
    }

    /**
     * Was dagegen spricht, den Eintrag jetzt zurückzunehmen. Vor allem muss noch gelten, was er bewirkt hat.
     * Neuere Einträge zum selben Gegenstand sind schon ausgeschlossen.
     */
    default @Nullable Hindernis hindernis(UUID ich, Eintrag<S> eintrag) {
        return null;
    }

    /**
     * Stellt den Stand davor wieder her und trägt das ins Protokoll ein, mit {@code nimmtZurueck}. Läuft in
     * {@code Zugriff.alsDienst} in einer Transaktion, nachdem {@link #hindernis} nichts gefunden hat. Ob die
     * Person das Dokument sieht, ist geprüft.
     *
     * <p>Sehen es danach andere als vorher, fragt sie mit der Antwort 409 nach.
     *
     * @param sichtBestaetigt die Person weiß, wer das Dokument danach sieht
     */
    default void nimmZurueck(UUID ich, Eintrag<S> eintrag, boolean sichtBestaetigt) {
        throw new UnsupportedOperationException();
    }
}
