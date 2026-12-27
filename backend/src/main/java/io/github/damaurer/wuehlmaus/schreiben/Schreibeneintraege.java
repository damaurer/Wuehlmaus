package io.github.damaurer.wuehlmaus.schreiben;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Schreibenart;
import io.github.damaurer.wuehlmaus.stammdaten.Stammdatenart;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Was eine Person selbst in ein Schreiben eingetragen hat, in der Tabelle {@code schreibeneintrag}. Es gelten die Rechte des
 * Aufrufers.
 */
@Component
class Schreibeneintraege {

    /** So steht ein Tag im Brief. */
    static final DateTimeFormatter TAG =
            DateTimeFormatter.ofPattern("dd.MM.uuuu").withResolverStyle(ResolverStyle.STRICT);

    private static final DateTimeFormatter EINGABE =
            DateTimeFormatter.ofPattern("d.M.uuuu").withResolverStyle(ResolverStyle.STRICT);

    private static final int TEXT_HOECHSTENS = 5_000;
    private static final int ABSATZ_HOECHSTENS = 1_000;
    private static final int ZEILE_HOECHSTENS = 150;

    private final JdbcClient jdbc;

    Schreibeneintraege(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Leer heißt, dort soll nichts stehen. */
    Map<Brieffeld, String> zu(UUID ich, UUID dokument, Schreibenart art) {
        Map<Brieffeld, String> eintraege = new EnumMap<>(Brieffeld.class);
        jdbc.sql("select feld, wert from schreibeneintrag where dokument_id = ? and person_id = ? and art = ?")
                .params(dokument, ich, art.gespeichert())
                .query(satz -> {
                    eintraege.put(Brieffeld.valueOf(satz.getString("feld")), satz.getString("wert"));
                });
        return eintraege;
    }

    /** @param wert {@code null}, damit wieder gilt, was die App vorschlägt */
    void setze(UUID ich, UUID dokument, Schreibenart art, Brieffeld feld, @Nullable String wert) {
        if (wert == null) {
            jdbc.sql("""
                            delete from schreibeneintrag
                             where dokument_id = ? and person_id = ? and art = ? and feld = ?
                            """).params(dokument, ich, art.gespeichert(), feld.name()).update();
            return;
        }
        jdbc.sql("""
                        insert into schreibeneintrag (dokument_id, person_id, art, feld, wert) values (?, ?, ?, ?, ?)
                        on conflict (dokument_id, person_id, art, feld) do update
                          set wert = excluded.wert, geaendert_am = now()
                        """)
                .params(dokument, ich, art.gespeichert(), feld.name(), pruefe(feld, wert))
                .update();
    }

    void verwirf(UUID ich, UUID dokument, Schreibenart art) {
        jdbc.sql("delete from schreibeneintrag where dokument_id = ? and person_id = ? and art = ?")
                .params(dokument, ich, art.gespeichert())
                .update();
    }

    private static String pruefe(Brieffeld feld, String wert) {
        String sauber = wert.replaceAll("\\R", "\n")
                .replaceAll("[\\p{Cntrl}&&[^\n]]", " ")
                .strip();
        if (sauber.isEmpty()) {
            return "";
        }
        return switch (feld.form()) {
            case JA_ODER_NEIN -> Briefangabe.EINGESETZT;
            case IBAN -> Stammdatenart.IBAN.bereinige(sauber);
            case TAG -> {
                try {
                    yield TAG.format(LocalDate.parse(sauber, EINGABE));
                } catch (DateTimeException e) {
                    throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("fakt.fehler.datum"));
                }
            }
            case ZEILE -> hoechstens(sauber.replace('\n', ' '), ZEILE_HOECHSTENS);
            case ABSATZ -> hoechstens(sauber, feld == Brieffeld.TEXT ? TEXT_HOECHSTENS : ABSATZ_HOECHSTENS);
        };
    }

    private static String hoechstens(String wert, int zeichen) {
        if (wert.length() > zeichen) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("formular.fehler.zuLang", "hoechstens", zeichen));
        }
        return wert;
    }
}
