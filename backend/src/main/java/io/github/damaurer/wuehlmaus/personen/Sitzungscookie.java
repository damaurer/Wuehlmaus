package io.github.damaurer.wuehlmaus.personen;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import java.util.Optional;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.web.util.WebUtils;

/** Das Cookie mit der Sitzung. Skripte im Browser können es nicht lesen, andere Seiten nicht mitschicken. */
final class Sitzungscookie {

    static final String NAME = "wuehlmaus_sitzung";

    /** Länger bewahrt kein Browser ein Cookie auf. Wann die Sitzung endet, entscheidet {@link Sitzungen}. */
    private static final Duration HALTBARKEIT = Duration.ofDays(400);

    private Sitzungscookie() {}

    static Optional<String> lies(HttpServletRequest anfrage) {
        return Optional.ofNullable(WebUtils.getCookie(anfrage, NAME)).map(Cookie::getValue);
    }

    static void setze(HttpServletRequest anfrage, HttpServletResponse antwort, String wert) {
        schreibe(anfrage, antwort, wert, HALTBARKEIT);
    }

    static void entferne(HttpServletRequest anfrage, HttpServletResponse antwort) {
        schreibe(anfrage, antwort, "", Duration.ZERO);
    }

    private static void schreibe(
            HttpServletRequest anfrage, HttpServletResponse antwort, String wert, Duration haltbarkeit) {
        antwort.addHeader(
                HttpHeaders.SET_COOKIE,
                ResponseCookie.from(NAME, wert)
                        .path("/api")
                        .httpOnly(true)
                        .secure(anfrage.isSecure())
                        .sameSite("Strict")
                        .maxAge(haltbarkeit)
                        .build()
                        .toString());
    }
}
