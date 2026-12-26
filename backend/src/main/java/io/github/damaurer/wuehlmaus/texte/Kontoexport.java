package io.github.damaurer.wuehlmaus.texte;

import java.util.List;
import java.util.Locale;

/**
 * Umsätze, wie eine Bank sie zum Herunterladen anbietet.
 *
 * @param konto eigene IBAN ohne Leerzeichen, wenn sie vor der Tabelle oder im Namen der Datei steht. Sonst leer
 * @param zeilen bei {@link Art#CAMT} je Buchung die Werte in der Reihenfolge von {@link Spalte}. Bei {@link Art#CSV} die
 *     Zeilen der Tabelle, wie sie dastehen, zuerst die Überschriften
 */
public record Kontoexport(Art art, String konto, List<List<String>> zeilen) {

    /** Steht kleingeschrieben in der Datenbank. */
    public enum Art {
        /** Der Standard ISO 20022. Was wo steht, ist bei jeder Bank gleich */
        CAMT,
        /** Jede Bank hat andere Spalten */
        CSV
    }

    /** Was CAMT zu jeder Buchung sagt. Was fehlt, ist leer. Die Reihenfolge steht in der Datenbank. */
    public enum Spalte {
        KONTO,
        /** Zum Beispiel {@code 2026-11-03} */
        TAG,
        /** Zum Beispiel {@code -85.00}, Ausgaben sind negativ */
        BETRAG,
        WAEHRUNG,
        /** Wer das Geld bekommen oder geschickt hat */
        NAME,
        IBAN,
        ZWECK,
        /** Hat der Auftraggeber vergeben */
        REFERENZ
    }

    /** Nur für {@link Art#CAMT}. */
    public static String wert(List<String> zeile, Spalte spalte) {
        return zeile.get(spalte.ordinal());
    }

    /** Die Überschriften. Sie sind bei jedem Export derselben Bank gleich. Leer bei {@link Art#CAMT}. */
    public String kopf() {
        return art == Art.CAMT ? "" : String.join("|", zeilen.getFirst()).toLowerCase(Locale.ROOT);
    }
}
