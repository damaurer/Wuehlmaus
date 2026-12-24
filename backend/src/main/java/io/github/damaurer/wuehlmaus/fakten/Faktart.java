package io.github.damaurer.wuehlmaus.fakten;

import java.util.Locale;

/** Steht kleingeschrieben in der Datenbank. */
public enum Faktart {
    IBAN,
    STEUER_ID,
    STEUERNUMMER,
    /** Alle anderen Nummern, zum Beispiel Kundennummer oder Aktenzeichen */
    NUMMER,
    BETRAG,
    /** Bis zu diesem Tag ist etwas zu tun */
    FRIST,
    DATUM,
    SONSTIGES;

    /** Solche Nummern finden feste Muster, nicht das LLM. */
    boolean ausMuster() {
        return this == IBAN || this == STEUER_ID || this == STEUERNUMMER;
    }

    /** Ob sich nachrechnen lässt, dass sie richtig abgelesen sind. */
    boolean mitPruefziffer() {
        return this == IBAN || this == STEUER_ID;
    }

    public String gespeichert() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Faktart aus(String gespeichert) {
        return valueOf(gespeichert.toUpperCase(Locale.ROOT));
    }
}
