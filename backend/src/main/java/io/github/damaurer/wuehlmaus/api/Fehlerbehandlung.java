package io.github.damaurer.wuehlmaus.api;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Macht aus jeder Ausnahme eine Antwort nach RFC 9457 mit Texten für die Oberfläche.
 *
 * <p>Die Texte hängen nur vom Status ab. Meldungen aus Ausnahmen können Eingaben oder Inhalte
 * enthalten und gehen nicht nach außen.
 */
@RestControllerAdvice
class Fehlerbehandlung extends ResponseEntityExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(Fehlerbehandlung.class);

    @ExceptionHandler
    ResponseEntity<Object> nichtGefunden(NichtGefunden fehler, WebRequest anfrage) {
        return handleExceptionInternal(fehler, null, new HttpHeaders(), HttpStatus.NOT_FOUND, anfrage);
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
        ProblemDetail antwort = ProblemDetail.forStatus(status);
        if (status.value() == HttpStatus.NOT_FOUND.value()) {
            antwort.setTitle("Nicht gefunden");
            antwort.setDetail("Das gibt es nicht, oder du hast keinen Zugriff darauf.");
        } else if (status.is4xxClientError()) {
            antwort.setTitle("Ungültige Anfrage");
            antwort.setDetail("Die Wühlmaus kann mit dieser Anfrage nichts anfangen.");
        } else {
            antwort.setTitle("Unerwarteter Fehler");
            antwort.setDetail("Das hat nicht geklappt. Näheres steht im Protokoll des Backends.");
        }
        return antwort;
    }
}
