package io.github.damaurer.wuehlmaus.zahlungen;

/**
 * Eine Überweisung in Euro.
 *
 * @param iban ohne Leerzeichen
 * @param betrag zum Beispiel {@code 1234.50}
 * @param zweck leer, wenn keiner angegeben ist
 */
record Zahlungsdaten(String empfaenger, String iban, String betrag, String zweck) {}
