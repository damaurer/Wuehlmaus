package io.github.damaurer.wuehlmaus.personen;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.context.HttpRequestResponseHolder;
import org.springframework.security.web.context.SecurityContextRepository;

/** Sagt Spring Security bei jeder Anfrage, zu wem das Sitzungscookie gehört. */
class Sitzungskontext implements SecurityContextRepository {

    private final Konten konten;

    Sitzungskontext(Konten konten) {
        this.konten = konten;
    }

    @Override
    @SuppressWarnings("removal")
    public SecurityContext loadContext(HttpRequestResponseHolder anfrageUndAntwort) {
        return Sitzungscookie.lies(anfrageUndAntwort.getRequest())
                .flatMap(konten::zuSitzung)
                .map(person -> new SecurityContextImpl(Absicherung.anmeldungVon(person)))
                .orElseGet(SecurityContextImpl::new);
    }

    /** Sitzungen beginnen und enden nur in {@link Konten}. */
    @Override
    public void saveContext(SecurityContext kontext, HttpServletRequest anfrage, HttpServletResponse antwort) {}

    @Override
    public boolean containsContext(HttpServletRequest anfrage) {
        return Sitzungscookie.lies(anfrage).isPresent();
    }
}
