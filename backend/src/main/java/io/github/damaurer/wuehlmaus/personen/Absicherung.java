package io.github.damaurer.wuehlmaus.personen;

import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configurers.CsrfConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * Lässt ohne Sitzung nur die Anmeldung und die Zustandsprüfung zu. Dazu kommt das Programm auf dem LLM-PC, es weist
 * sich mit einem eigenen Schlüssel aus.
 *
 * <p>Neue Adressen sind damit von selbst geschützt. Was nur der Verwalter darf, steht mit
 * {@code @PreAuthorize} an der Methode, die es tut.
 */
@Configuration(proxyBeanMethods = false)
@EnableMethodSecurity
class Absicherung {

    @Bean
    SecurityFilterChain filterkette(
            HttpSecurity http,
            Konten konten,
            Anbieter anbieter,
            @Qualifier("handlerExceptionResolver") HandlerExceptionResolver fehler) {
        String[] rollen = Arrays.stream(Person.Rolle.values()).map(Enum::name).toArray(String[]::new);
        // Ohne Anmeldedienst gibt es seine Adressen nicht, dann verhalten sie sich wie jede andere unbekannte.
        String[] vomAnbieter = anbieter.einstellung().isPresent()
                ? new String[] {"/api" + AnbieterController.BEGINN, "/api" + AnbieterController.ANTWORT}
                : new String[0];
        return http.securityContext(kontext -> kontext.securityContextRepository(new Sitzungskontext(konten)))
                .sessionManagement(sitzung -> sitzung.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(CsrfConfigurer::spa)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(anfragen -> anfragen.dispatcherTypeMatchers(DispatcherType.ERROR)
                        .permitAll()
                        .requestMatchers("/api/anmeldung", "/api/anmeldung/ersteinrichtung")
                        .permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/zustand", "/api/llm/bedarf", "/actuator/health")
                        .permitAll()
                        .requestMatchers(vomAnbieter)
                        .permitAll()
                        .requestMatchers("/api/ich/passwort", "/api/ich/sprache")
                        .authenticated()
                        // Mit vorläufigem Passwort hat eine Person noch keine Rolle, siehe anmeldungVon.
                        .anyRequest()
                        .hasAnyRole(rollen))
                .exceptionHandling(ausnahmen -> ausnahmen
                        .authenticationEntryPoint(
                                (anfrage, antwort, e) -> fehler.resolveException(anfrage, antwort, null, e))
                        .accessDeniedHandler(
                                (anfrage, antwort, e) -> fehler.resolveException(anfrage, antwort, null, e)))
                .addFilterAfter(new ImNamenDerPerson(), AuthorizationFilter.class)
                .build();
    }

    static Authentication anmeldungVon(Angemeldet person) {
        List<GrantedAuthority> rollen = person.passwortVorlaeufig()
                ? AuthorityUtils.NO_AUTHORITIES
                : AuthorityUtils.createAuthorityList("ROLE_" + person.rolle().name());
        return UsernamePasswordAuthenticationToken.authenticated(person, null, rollen);
    }

    /** Alle Datenbankzugriffe einer Anfrage laufen mit den Rechten der angemeldeten Person. */
    private static class ImNamenDerPerson extends OncePerRequestFilter {

        @Override
        protected void doFilterInternal(HttpServletRequest anfrage, HttpServletResponse antwort, FilterChain kette)
                throws ServletException, IOException {
            Authentication anmeldung = SecurityContextHolder.getContext().getAuthentication();
            if (anmeldung == null || !(anmeldung.getPrincipal() instanceof Angemeldet person)) {
                kette.doFilter(anfrage, antwort);
                return;
            }
            try {
                Zugriff.alsPerson(person.id(), () -> {
                    kette.doFilter(anfrage, antwort);
                    return null;
                });
            } catch (ServletException | IOException | RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new ServletException(e);
            }
        }
    }
}
