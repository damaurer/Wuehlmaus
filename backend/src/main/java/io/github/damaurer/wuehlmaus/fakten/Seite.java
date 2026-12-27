package io.github.damaurer.wuehlmaus.fakten;

import io.github.damaurer.wuehlmaus.einordnung.KiAnweisungen;

/** @param text wie er gespeichert ist */
record Seite(int nr, String text) {

    /** Ohne Sätze, die sich an eine KI wenden. Alles Übrige steht an derselben Stelle. */
    String lesbar() {
        return KiAnweisungen.ueberdecke(text);
    }
}
