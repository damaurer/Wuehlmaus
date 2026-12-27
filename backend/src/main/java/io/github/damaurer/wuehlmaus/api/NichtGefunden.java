package io.github.damaurer.wuehlmaus.api;

/**
 * Das Gesuchte ist nicht vorhanden oder für die Person gesperrt.
 *
 * <p>Beides ergibt dieselbe Antwort. Deshalb nimmt die Ausnahme keine Begründung an.
 */
public class NichtGefunden extends RuntimeException {}
