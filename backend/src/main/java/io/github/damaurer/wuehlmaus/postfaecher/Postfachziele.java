package io.github.damaurer.wuehlmaus.postfaecher;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.zugaenge.Ausgang;
import io.github.damaurer.wuehlmaus.zugaenge.Ziel;
import io.github.damaurer.wuehlmaus.zugaenge.Zielquelle;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Lässt den {@link Ausgang} zu den Mailservern. Anders als beim LLM bestätigt sie nicht erst der Verwalter: Postfächer
 * liegen fast immer im Internet, und dorthin geht nichts als die Anmeldung der Person selbst.
 *
 * <p>Der Verwalter sieht in den Einstellungen nur die Server, nicht wessen Postfach dort liegt.
 */
@Component
class Postfachziele implements Zielquelle {

    record Server(String rechner, int port) {}

    private final JdbcClient jdbc;
    private final ConcurrentHashMap<UUID, Server> geprueft = new ConcurrentHashMap<>();

    Postfachziele(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Ziel> ziele() {
        List<Server> gespeichert = jdbc.sql("""
                        select rechner, port from postfach where zugang_id is not null
                         union select senden_rechner, senden_port from postfach where senden_erlaubt
                         order by rechner, port
                        """).query(Server.class).list();
        return Stream.concat(gespeichert.stream(), geprueft.values().stream())
                .distinct()
                .map(server -> new Ziel(
                        server.rechner(),
                        server.port(),
                        Text.von("ziel.postfach"),
                        Text.von("ziel.postfachInhalt"),
                        true))
                .toList();
    }

    /** Für einen Test vor dem Speichern. Gilt nach {@link Ausgang#aktualisiere()} bis {@link #vergiss}. */
    UUID merke(Server server) {
        UUID id = UUID.randomUUID();
        geprueft.put(id, server);
        return id;
    }

    void vergiss(UUID id) {
        geprueft.remove(id);
    }
}
