package io.github.damaurer.wuehlmaus.testsatz;

import java.util.List;

/** Fragen nacheinander im selben Gespräch. Was die Angaben bedeuten, steht oben in {@code gespraeche.yaml}. */
public record Testgespraech(String von, List<Schritt> fragen) {

    /**
     * @param bei Namen, leer für alle
     * @param antwort leer, wenn die Antwort dort in keinem Dokument steht
     */
    public record Schritt(
            String frage, String gesucht, List<String> bei, List<String> antwort, List<String> dokumente) {}
}
