package io.github.damaurer.wuehlmaus.texte;

import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Was eine E-Rechnung in ihren Daten sagt, also XRechnung oder ZUGFeRD. Nichts davon ist von einem Bild abgelesen.
 *
 * @param seite dort steht die lesbare Ansicht der Daten. Bei PDF folgt sie auf die sichtbaren Seiten
 * @param format zum Beispiel {@code XRechnung}
 * @param gutschrift statt einer Rechnung
 */
public record ERechnung(int seite, String format, boolean gutschrift, List<Angabe> angaben) {

    /** Steht so in der Datenbank. */
    public enum Feld {
        RECHNUNGSNUMMER,
        RECHNUNGSDATUM,
        AUSSTELLER,
        EMPFAENGER,
        /** Was noch zu zahlen ist, bei einer Gutschrift, was zurückkommt */
        ZAHLBETRAG,
        /** Mit Umsatzsteuer, ohne schon Gezahltes abzuziehen */
        RECHNUNGSBETRAG,
        NETTOBETRAG,
        UMSATZSTEUER,
        /** Bis dahin ist zu zahlen */
        FAELLIG,
        /** Dann bucht der Aussteller ab */
        ABBUCHUNG,
        /** Dorthin ist zu zahlen */
        IBAN,
        /** Von dort bucht der Aussteller ab */
        IBAN_ABBUCHUNG,
        VERWENDUNGSZWECK,
        MANDATSREFERENZ,
        GLAEUBIGER_ID,
        STEUERNUMMER,
        UMSATZSTEUER_ID,
        KUNDENNUMMER,
        VERTRAGSNUMMER,
        BESTELLNUMMER,
        ABRECHNUNGSOBJEKT
    }

    /**
     * @param wert wie er in der lesbaren Ansicht steht
     * @param vergleichswert Beträge als {@code 1234.50}, Tage als {@code 2025-02-13}, alles andere wie {@code wert}
     * @param anfang Stelle im Text der Seite, bis {@code ende}
     */
    public record Angabe(Feld feld, String wert, String vergleichswert, int anfang, int ende) {}

    public Stream<Angabe> alle(Feld feld) {
        return angaben.stream().filter(angabe -> angabe.feld() == feld);
    }

    public Optional<Angabe> erste(Feld feld) {
        return alle(feld).findFirst();
    }
}
