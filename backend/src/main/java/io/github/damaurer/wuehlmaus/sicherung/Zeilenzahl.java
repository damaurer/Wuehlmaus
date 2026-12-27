package io.github.damaurer.wuehlmaus.sicherung;

import org.springframework.jdbc.core.simple.JdbcClient;

final class Zeilenzahl {

    private Zeilenzahl() {}

    /** @param tabelle aus dem Katalog der Datenbank, ein Name lässt sich nicht als Wert übergeben */
    static long von(JdbcClient jdbc, String tabelle) {
        return jdbc.sql("select count(*) from \"" + tabelle.replace("\"", "\"\"") + "\"")
                .query(Long.class)
                .single();
    }
}
