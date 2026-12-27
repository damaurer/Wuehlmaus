package io.github.damaurer.wuehlmaus.api;

import org.springframework.http.HttpStatus;

/**
 * Lehnt eine Eingabe mit einem Text ab, den die Oberfläche zeigt.
 *
 * <p>Der Text sagt, was zu tun ist. Er enthält keine Eingaben und verrät nichts, was die Person
 * nicht sehen darf.
 */
public class Abgelehnt extends RuntimeException {

    private final HttpStatus status;
    private final Text text;

    public Abgelehnt(HttpStatus status, Text text) {
        super(text.schluessel());
        this.status = status;
        this.text = text;
    }

    HttpStatus status() {
        return status;
    }

    public Text text() {
        return text;
    }
}
