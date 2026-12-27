package io.github.damaurer.wuehlmaus.kontobewegungen;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Eine Buchung, egal in wie vielen Exporten sie steht.
 *
 * @param betrag Ausgaben sind negativ
 * @param name wer das Geld bekommen oder geschickt hat, leer, wenn der Export es nicht sagt
 * @param iban dessen Konto oder leer
 */
public record Kontobuchung(
        UUID vorgang, LocalDate tag, BigDecimal betrag, String waehrung, String name, String iban, String zweck) {

    static Kontobuchung lies(ResultSet satz, int nr) throws SQLException {
        return new Kontobuchung(
                satz.getObject("vorgang", UUID.class),
                satz.getObject("tag", LocalDate.class),
                satz.getBigDecimal("betrag"),
                satz.getString("waehrung"),
                satz.getString("name"),
                satz.getString("iban"),
                satz.getString("zweck"));
    }
}
