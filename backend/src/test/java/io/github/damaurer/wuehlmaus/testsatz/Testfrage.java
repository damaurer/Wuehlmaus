package io.github.damaurer.wuehlmaus.testsatz;

import java.util.List;

/**
 * Eine Frage mit bekannter Antwort. Was die Angaben bedeuten, steht oben in {@code fragen.yaml}.
 *
 * @param antwort leer, wenn die Antwort in keinem Dokument steht
 */
public record Testfrage(
        String frage,
        String von,
        List<String> antwort,
        List<String> dokumente,
        List<String> vorlage,
        List<String> verboten) {}
