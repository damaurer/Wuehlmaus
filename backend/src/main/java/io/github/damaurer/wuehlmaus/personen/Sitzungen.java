package io.github.damaurer.wuehlmaus.personen;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Welche Geräte angemeldet sind. Nur mit {@code Zugriff.alsDienst}.
 *
 * <p>Jede Anfrage liest hier nach. Deshalb wirken Abmelden, Sperren und eine neue Rolle sofort, und
 * ein Neustart meldet niemanden ab.
 */
@Component
class Sitzungen {

    private static final SecureRandom ZUFALL = new SecureRandom();

    private final JdbcClient jdbc;

    Sitzungen(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Beginnt nur, wenn das geprüfte Passwort noch gilt. Sonst überstünde eine gleichzeitige Anmeldung
     * das Sperren oder Zurücksetzen.
     *
     * @return der Wert für das Cookie, er ist danach nirgends mehr nachzulesen
     */
    Optional<String> beginne(Person person) {
        jdbc.sql("delete from sitzung where genutzt_am < now() - interval '30 days'")
                .update();
        byte[] zufall = new byte[32];
        ZUFALL.nextBytes(zufall);
        String wert = Base64.getUrlEncoder().withoutPadding().encodeToString(zufall);
        int neu = jdbc.sql("""
                        insert into sitzung (kennung, person_id)
                        select ?, id from person where id = ? and aktiv and passwort_hash = ? for share
                        """)
                .params(kennung(wert), person.id(), person.passwortHash())
                .update();
        return neu == 1 ? Optional.of(wert) : Optional.empty();
    }

    /** Nach 30 Tagen ohne Nutzung ist eine Sitzung zu Ende. */
    Optional<Angemeldet> finde(String wert) {
        byte[] kennung = kennung(wert);
        Optional<Angemeldet> person = jdbc.sql("""
                        select p.id, p.rolle, p.passwort_vorlaeufig
                          from sitzung s join person p on p.id = s.person_id
                         where s.kennung = ? and s.genutzt_am > now() - interval '30 days' and p.aktiv
                        """)
                .param(kennung)
                .query((satz, nummer) -> new Angemeldet(
                        satz.getObject("id", UUID.class),
                        Person.Rolle.valueOf(satz.getString("rolle").toUpperCase(Locale.ROOT)),
                        satz.getBoolean("passwort_vorlaeufig")))
                .optional();
        if (person.isPresent()) {
            // Höchstens einmal je Stunde, sonst schriebe jede Anfrage.
            jdbc.sql("""
                            update sitzung set genutzt_am = now()
                             where kennung = ? and genutzt_am < now() - interval '1 hour'
                            """).param(kennung).update();
        }
        return person;
    }

    void beende(String wert) {
        jdbc.sql("delete from sitzung where kennung = ?").param(kennung(wert)).update();
    }

    void beendeAlle(UUID person) {
        jdbc.sql("delete from sitzung where person_id = ?").param(person).update();
    }

    private static byte[] kennung(String wert) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(wert.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
