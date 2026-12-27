package io.github.damaurer.wuehlmaus.mitteilungen;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.stammdaten.Stammdatenart;
import java.sql.Types;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Was sich bei einer Person gerade ändert, höchstens ein Vorhaben je Person. Lesen und ändern kann es nur sie selbst, das
 * sichert auch der Zeilenschutz. Läuft mit {@code Zugriff.alsPerson}.
 */
@Component
public class Angabenwechsel {

    /**
     * @param anschrift die neue, fehlt, wenn sie bleibt
     * @param iban die neue, ebenso
     */
    public record Wechsel(
            @Nullable String anschrift, @Nullable String iban, LocalDate gueltigAb) {}

    private final JdbcClient jdbc;

    Angabenwechsel(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Wechsel> zu(UUID ich) {
        return jdbc.sql("select anschrift, iban, gueltig_ab from angabenwechsel where person_id = ?")
                .param(ich)
                .query(Wechsel.class)
                .optional();
    }

    /**
     * Beginnt das Vorhaben oder ändert es. Wer schon Bescheid weiß, weiß dann etwas Falsches und gilt wieder als offen.
     *
     * @param gueltigAb fehlt nur bei einer unvollständigen Eingabe
     */
    @Transactional
    void setze(UUID ich, @Nullable String anschrift, @Nullable String iban, @Nullable LocalDate gueltigAb) {
        String neueAnschrift = bereinige(Stammdatenart.ANSCHRIFT, anschrift);
        String neueIban = bereinige(Stammdatenart.IBAN, iban);
        if (neueAnschrift == null && neueIban == null) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("umzug.fehler.nichts"));
        }
        if (gueltigAb == null) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("umzug.fehler.tag"));
        }
        Wechsel neu = new Wechsel(neueAnschrift, neueIban, gueltigAb);
        if (zu(ich).filter(neu::equals).isPresent()) {
            return;
        }
        jdbc.sql("""
                        insert into angabenwechsel (person_id, anschrift, iban, gueltig_ab)
                        values (:ich, :anschrift, :iban, :ab)
                        on conflict (person_id) do update
                          set anschrift = excluded.anschrift, iban = excluded.iban, gueltig_ab = excluded.gueltig_ab
                        """)
                .param("ich", ich)
                .param("anschrift", neueAnschrift, Types.VARCHAR)
                .param("iban", neueIban, Types.VARCHAR)
                .param("ab", gueltigAb)
                .update();
        jdbc.sql("delete from mitteilung where person_id = ? and stand in ('verschickt', 'erledigt')")
                .param(ich)
                .update();
    }

    private static @Nullable String bereinige(Stammdatenart art, @Nullable String eingabe) {
        return eingabe == null || eingabe.isBlank() ? null : art.bereinige(eingabe);
    }

    /** Danach weiß die App auch nicht mehr, wer Bescheid weiß. */
    void beende(UUID ich) {
        jdbc.sql("delete from angabenwechsel where person_id = ?").param(ich).update();
    }
}
