package io.github.damaurer.wuehlmaus.dokumente;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Die Kategorien, nach denen Dokumente geordnet sind. Eine neue entsteht nur, wenn eine Person das
 * bestätigt, sonst gäbe es bald Versicherung, Versicherungen und Kfz-Versicherung nebeneinander.
 *
 * <p>Mit {@code Zugriff.alsPerson} liefern die Abfragen nur die vorgegebenen und die von Dokumenten, die
 * die Person sehen darf.
 */
@Component
public class Kategorien {

    /**
     * @param umfasst was außer dem Offensichtlichen dazugehört, manchmal leer
     * @param nachBetroffenemJahr zählt das Jahr, um das es geht, und nicht das des Datums, siehe {@link Ordnerschema#jahr}
     */
    public record Kategorie(UUID id, String name, String umfasst, boolean nachBetroffenemJahr) {}

    private static final int AEHNLICHE = 3;

    private final JdbcClient jdbc;

    Kategorien(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<String> alle() {
        return jdbc.sql("select name from kategorie order by lower(name)")
                .query(String.class)
                .list();
    }

    /** Die vorgegebenen zuerst, „Sonstiges“ als letzte davon. */
    public List<Kategorie> mitUmfang() {
        return jdbc.sql("""
                        select id, name, umfasst, nach_betroffenem_jahr from kategorie
                         order by not vorgegeben, name = 'Sonstiges', id
                        """).query(Kategorie.class).list();
    }

    /** Groß- und Kleinschreibung ist egal. */
    public Optional<UUID> finde(String name) {
        return jdbc.sql("select id from kategorie where lower(name) = lower(?)")
                .param(name)
                .query(UUID.class)
                .optional();
    }

    public boolean gibtEs(String name) {
        return finde(name).isPresent();
    }

    /**
     * Vorhandene, die vermutlich dasselbe meinen, die ähnlichste zuerst: andere Beugung, Tippfehler, ein
     * verwandtes oder zusammengesetztes Wort wie Wohnung oder Autoversicherung, oder etwas, das ausdrücklich dazugehört.
     */
    public List<String> aehnliche(String name) {
        return jdbc.sql("""
                        select name from (
                          select k.name, similarity(lower(k.name), lower(:name)) as schreibweise,
                                 exists (
                                   select from suchwoerter(k.name) v, suchwoerter(:name) n,
                                          lateral (select trim('''' from v::text) as da, trim('''' from n::text) as neu) w
                                    where da = neu
                                       or length(da) >= 4 and (starts_with(neu, da) or right(neu, length(da)) = da)
                                       or length(neu) >= 4 and (starts_with(da, neu) or right(da, length(neu)) = neu)) as wort,
                                 exists (
                                   select from suchwoerter(:name) n where to_tsvector('deutsch', k.umfasst) @@ n) as umfasst
                            from kategorie k) k
                         where schreibweise >= 0.45 or wort or umfasst
                         order by wort desc, schreibweise desc, lower(name) limit :hoechstens
                        """)
                .param("name", name)
                .param("hoechstens", AEHNLICHE)
                .query(String.class)
                .list();
    }

    /** Die vorhandene oder eine neue. Nur mit {@code Zugriff.alsDienst} und nach einer Bestätigung. */
    UUID findeOderLegeAn(String name) {
        jdbc.sql("insert into kategorie (name) values (?) on conflict do nothing")
                .param(name)
                .update();
        return jdbc.sql("select id from kategorie where lower(name) = lower(?)")
                .param(name)
                .query(UUID.class)
                .single();
    }
}
