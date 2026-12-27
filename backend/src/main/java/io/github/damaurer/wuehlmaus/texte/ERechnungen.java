package io.github.damaurer.wuehlmaus.texte;

import io.github.damaurer.wuehlmaus.texte.ERechnung.Angabe;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Die Daten der E-Rechnungen in der Datenbank. Es gelten die Rechte des Aufrufers. */
@Component
public class ERechnungen {

    private final JdbcClient jdbc;
    private final JsonMapper json;

    ERechnungen(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** Leer, wenn das Dokument keine ist. */
    public Optional<ERechnung> zu(UUID dokument) {
        return jdbc.sql("select seite, format, gutschrift, angaben from erechnung where dokument_id = ?")
                .param(dokument)
                .query((satz, zeile) -> new ERechnung(
                        satz.getInt("seite"),
                        satz.getString("format"),
                        satz.getBoolean("gutschrift"),
                        List.of(json.readValue(satz.getString("angaben"), Angabe[].class))))
                .optional();
    }

    /** Die Seite mit der lesbaren Ansicht muss schon gespeichert sein. */
    void speichere(UUID dokument, ERechnung rechnung) {
        jdbc.sql("""
                        insert into erechnung (dokument_id, seite, format, gutschrift, angaben)
                        values (?, ?, ?, ?, ?::jsonb)
                        """)
                .params(
                        dokument,
                        rechnung.seite(),
                        rechnung.format(),
                        rechnung.gutschrift(),
                        json.writeValueAsString(rechnung.angaben()))
                .update();
    }
}
