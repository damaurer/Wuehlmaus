package io.github.damaurer.wuehlmaus.personen;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.InstantSource;
import java.util.HexFormat;
import java.util.Locale;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Prüft den Code, ohne den das erste Konto nicht entsteht. Nur mit {@code Zugriff.alsDienst}.
 *
 * <p>Einen neuen gibt es nur am Gerät, siehe {@link Einrichtungsbefehl}.
 */
@Component
class Einrichtungscodes {

    private final JdbcClient jdbc;
    private final Anmeldebremse bremse = new Anmeldebremse(InstantSource.system());

    Einrichtungscodes(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Lehnt falsche, abgelaufene und benutzte Codes ab. Ein richtiger gilt danach weiter. */
    void pruefe(@Nullable String code) {
        byte[] gueltig = jdbc.sql("select kennung from einrichtungscode where gueltig_bis > now()")
                .query(byte[].class)
                .optional()
                .orElseThrow(Einrichtungscodes::falsch);
        // Gezählt wird je Code: Ein neuer vom Gerät gilt sofort, auch wenn jemand anderes gerade rät.
        String gezaehlt = HexFormat.of().formatHex(gueltig);
        bremse.versuch(gezaehlt);
        if (code == null || !MessageDigest.isEqual(gueltig, kennung(code))) {
            throw falsch();
        }
        bremse.erfolg(gezaehlt);
    }

    /** Danach gilt er nicht mehr. Läuft in derselben Transaktion wie das Anlegen des Kontos. */
    void loeseEin(String code) {
        int eingeloest = jdbc.sql("delete from einrichtungscode where kennung = ? and gueltig_bis > now()")
                .param(kennung(code))
                .update();
        if (eingeloest == 0) {
            throw falsch();
        }
    }

    /** Groß geschrieben oder ohne Striche ist er derselbe, Handys ändern das beim Tippen gern. */
    static byte[] kennung(String code) {
        String einheitlich = code.replaceAll("[\\s-]", "").toLowerCase(Locale.ROOT);
        try {
            return MessageDigest.getInstance("SHA-256").digest(einheitlich.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Abgelehnt falsch() {
        return new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("konto.fehler.einrichtungscode"));
    }
}
