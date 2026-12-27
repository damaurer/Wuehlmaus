package io.github.damaurer.wuehlmaus.auftraege;

import io.github.damaurer.wuehlmaus.api.Text;
import java.time.Duration;
import java.time.LocalTime;
import java.util.Optional;

/**
 * Sagt, was bei einer Art von Aufträgen zu tun ist. Jede Bean dieses Typs wird von selbst gefunden.
 *
 * <p>Nach einem Absturz oder Fehler läuft {@link #fuehreAus} noch einmal von vorn und muss das
 * vertragen. Genau einmal wirksam wird nur der zurückgegebene {@link Abschluss}.
 */
public interface Auftragsart {

    /**
     * Speichert das Ergebnis in derselben Transaktion, die den Auftrag als fertig vermerkt. Hierher
     * gehören Änderungen an der Datenbank und Folgeaufträge, aber nichts, was lange dauert.
     */
    @FunctionalInterface
    interface Abschluss {

        Abschluss NICHTS = () -> {};

        void speichere();
    }

    /** Steht in der Datenbank und darf sich deshalb nicht mehr ändern. */
    String name();

    /** Was die Arbeit tut, in Worten für die Oberfläche und ohne Inhalte. */
    Text bezeichnung();

    /**
     * Läuft mit {@code Zugriff.alsDienst} und ohne Transaktion. Eine Ausnahme heißt: später noch
     * einmal versuchen. Wird der Thread unterbrochen, muss die Arbeit bald enden.
     */
    Abschluss fuehreAus(Auftrag auftrag) throws Exception;

    /**
     * Solche Aufträge warten, bis ein LLM bereit ist, und laufen einer nach dem anderen in einer eigenen
     * Spur. Sie machen immer Platz, siehe {@link #machtPlatz()}.
     */
    default boolean brauchtLlm() {
        return false;
    }

    /**
     * Von den Aufträgen, die ein LLM brauchen, kann diese auch das Ersatzmodell erledigen, wenn das LLM lange
     * fehlt. Die Art fragt dann selbst, welches Modell gerade da ist, und bleibt bis zum Ende dabei.
     */
    default boolean gehtMitErsatzmodell() {
        return false;
    }

    /**
     * Für Arbeit, die viel rechnet: Solange jemand im Chat auf eine Antwort wartet, beginnt sie nicht, und
     * laufende wird unterbrochen. Sie kommt danach von vorn an die Reihe, ohne dass es als Versuch zählt.
     * Wer beim Unterbrechen schon etwas hat, gibt dafür einen {@link Abschluss} zurück, er gilt noch.
     */
    default boolean machtPlatz() {
        return brauchtLlm();
    }

    /** Danach wird die Arbeit unterbrochen, und der Versuch gilt als gescheitert. */
    default Duration hoechstdauer() {
        return Duration.ofMinutes(10);
    }

    /**
     * Uhrzeit einer Tagesaufgabe. Sie stellt sich selbst ein. War die Anwendung da gerade aus, holt
     * sie den letzten Termin nach, frühere nicht.
     */
    default Optional<LocalTime> taeglichUm() {
        return Optional.empty();
    }
}
