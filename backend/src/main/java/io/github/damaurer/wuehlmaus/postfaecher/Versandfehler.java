package io.github.damaurer.wuehlmaus.postfaecher;

import java.util.Locale;

/** Warum eine E-Mail sicher nicht hinausging. Steht kleingeschrieben in der Datenbank. */
public enum Versandfehler {
    /** Den Rechner gibt es nicht */
    UNBEKANNT,
    NICHT_ERREICHBAR,
    /** Er spricht nicht verschlüsselt, oder sein Zertifikat gilt nicht */
    VERSCHLUESSELUNG,
    /** Dort antwortet niemand, der E-Mails annimmt */
    KEIN_MAILSERVER,
    ANMELDUNG,
    /** Der Server lässt diese Adresse nicht als Absender zu */
    ABSENDER,
    EMPFAENGER,
    ZU_GROSS,
    /** Der Server hat die fertige Nachricht abgelehnt */
    ABGELEHNT,
    /** Unterwegs, aber sicher vor der Übergabe */
    ABGEBROCHEN,
    /** Der Abholer läuft nicht */
    OHNE_ABHOLER,
    /** Der Hauptschlüssel fehlt, mit dem die Anmeldung verschlüsselt ist */
    OHNE_SCHLUESSEL,
    /** Das Postfach ist inzwischen getrennt oder darf nicht mehr senden */
    NICHT_ERLAUBT,
    /** Seit der Bestätigung ist zu viel Zeit vergangen */
    ZU_ALT;

    public String gespeichert() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Versandfehler aus(String gespeichert) {
        return valueOf(gespeichert.toUpperCase(Locale.ROOT));
    }
}
