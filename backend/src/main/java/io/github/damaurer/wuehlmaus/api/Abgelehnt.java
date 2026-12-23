package io.github.damaurer.wuehlmaus.api;

import org.springframework.http.HttpStatus;

/**
 * Lehnt eine Eingabe mit einem Text ab, den die Oberfläche unverändert zeigt.
 *
 * <p>Der Text sagt, was zu tun ist. Er enthält keine Eingaben und verrät nichts, was die Person
 * nicht sehen darf.
 */
public class Abgelehnt extends RuntimeException {

    private final HttpStatus status;
    private final String titel;
    private final String detail;

    public Abgelehnt(HttpStatus status, String titel, String detail) {
        this.status = status;
        this.titel = titel;
        this.detail = detail;
    }

    HttpStatus status() {
        return status;
    }

    String titel() {
        return titel;
    }

    public String detail() {
        return detail;
    }
}
