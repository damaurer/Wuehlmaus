package io.github.damaurer.wuehlmaus.personen;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import java.util.Optional;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.web.util.WebUtils;

/** Cookies rund um den fremden Anmeldedienst. Nur dessen Adressen bekommen sie zu sehen. */
enum Anbietercookie {
    /**
     * Bindet eine begonnene Anmeldung an diesen Browser. Es muss beim Rücksprung vom Dienst mitkommen, deshalb „Lax“:
     * Bei „Strict“ hielte der Browser es zurück.
     */
    VORGANG("wuehlmaus_anbieter", "Lax", Anbieteranmeldung.FRIST),
    /**
     * Jemand hat sich hier abgemeldet. Beim Dienst ist er es womöglich noch, und an einem gemeinsamen Gerät käme die
     * nächste Person sonst ohne Passwort in sein Konto.
     */
    ABGEMELDET("wuehlmaus_abgemeldet", "Strict", Duration.ofDays(400));

    private final String name;
    private final String fremdeSeiten;
    private final Duration haltbarkeit;

    Anbietercookie(String name, String fremdeSeiten, Duration haltbarkeit) {
        this.name = name;
        this.fremdeSeiten = fremdeSeiten;
        this.haltbarkeit = haltbarkeit;
    }

    Optional<String> lies(HttpServletRequest anfrage) {
        return Optional.ofNullable(WebUtils.getCookie(anfrage, name)).map(Cookie::getValue);
    }

    void setze(HttpServletRequest anfrage, HttpServletResponse antwort, String wert) {
        schreibe(anfrage, antwort, wert, haltbarkeit);
    }

    void entferne(HttpServletRequest anfrage, HttpServletResponse antwort) {
        schreibe(anfrage, antwort, "", Duration.ZERO);
    }

    private void schreibe(HttpServletRequest anfrage, HttpServletResponse antwort, String wert, Duration dauer) {
        antwort.addHeader(
                HttpHeaders.SET_COOKIE,
                ResponseCookie.from(name, wert)
                        .path("/api/anmeldung/anbieter")
                        .httpOnly(true)
                        .secure(anfrage.isSecure())
                        .sameSite(fremdeSeiten)
                        .maxAge(dauer)
                        .build()
                        .toString());
    }
}
