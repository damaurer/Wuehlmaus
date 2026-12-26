package io.github.damaurer.wuehlmaus.zahlungen;

import java.util.List;

/**
 * Woran sich im Kontoauszug erkennen lässt, dass eine Rechnung bezahlt ist.
 *
 * @param rechnungsnummern ohne doppelte. Eine Rechnung hat genau eine, bei mehreren steht nicht fest, welche es ist
 * @param nummern alle, die man beim Bezahlen angeben könnte. Kundennummern und Kassenzeichen stehen auch auf anderen
 *     Rechnungen desselben Absenders
 */
public record Erkennungszeichen(Zahlung zahlung, List<String> rechnungsnummern, List<String> nummern) {}
