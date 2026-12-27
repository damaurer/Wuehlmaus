package io.github.damaurer.wuehlmaus.api;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Macht aus jeder Ausnahme eine Antwort nach RFC 9457 mit Texten für die Oberfläche.
 *
 * <p>Die Texte hängen nur vom Status ab, außer bei {@link Abgelehnt}. Meldungen aus anderen
 * Ausnahmen können Eingaben oder Inhalte enthalten und gehen nicht nach außen.
 */
@RestControllerAdvice
class Fehlerbehandlung extends ResponseEntityExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(Fehlerbehandlung.class);

    @ExceptionHandler
    ResponseEntity<Object> nichtGefunden(NichtGefunden fehler, WebRequest anfrage) {
        return handleExceptionInternal(fehler, null, new HttpHeaders(), HttpStatus.NOT_FOUND, anfrage);
    }

    /** Der einzige Fall, in dem die Ausnahme den Text mitbringt. */
    @ExceptionHandler
    ResponseEntity<Object> abgelehnt(Abgelehnt fehler) {
        return new ResponseEntity<>(antwort(fehler.status(), fehler.text()), fehler.status());
    }

    @ExceptionHandler
    ResponseEntity<Object> nichtAngemeldet(AuthenticationException fehler, WebRequest anfrage) {
        return handleExceptionInternal(fehler, null, new HttpHeaders(), HttpStatus.UNAUTHORIZED, anfrage);
    }

    @ExceptionHandler
    ResponseEntity<Object> nichtErlaubt(AccessDeniedException fehler, WebRequest anfrage) {
        return handleExceptionInternal(fehler, null, new HttpHeaders(), HttpStatus.FORBIDDEN, anfrage);
    }

    @ExceptionHandler
    ResponseEntity<Object> unerwartet(Exception fehler, WebRequest anfrage) {
        return handleExceptionInternal(fehler, null, new HttpHeaders(), HttpStatus.INTERNAL_SERVER_ERROR, anfrage);
    }

    @Override
    protected ResponseEntity<Object> createResponseEntity(
            Object inhalt, HttpHeaders kopf, HttpStatusCode status, WebRequest anfrage) {
        return new ResponseEntity<>(antwort(status), kopf, status);
    }

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception fehler, Object inhalt, HttpHeaders kopf, HttpStatusCode status, WebRequest anfrage) {
        if (status.is5xxServerError()) {
            LOG.error("Anfrage fehlgeschlagen", fehler);
        }
        return super.handleExceptionInternal(fehler, inhalt, kopf, status, anfrage);
    }

    private static ProblemDetail antwort(HttpStatusCode status) {
        return switch (status.value()) {
            case 401 -> antwort(status, Text.von("fehler.nichtAngemeldet"));
            case 403 -> antwort(status, Text.von("fehler.nichtErlaubt"));
            case 404 -> antwort(status, Text.von("fehler.nichtGefunden"));
            default ->
                status.is4xxClientError()
                        ? antwort(status, Text.von("fehler.ungueltigeAnfrage"))
                        : antwort(status, Text.von("fehler.unerwartet"));
        };
    }

    private static ProblemDetail antwort(HttpStatusCode status, Text text) {
        ProblemDetail antwort = ProblemDetail.forStatus(status);
        antwort.setProperty("text", text);
        return antwort;
    }
}
