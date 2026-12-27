package io.github.damaurer.wuehlmaus.personen;

import io.github.damaurer.wuehlmaus.datenbank.Geraetebefehl;
import java.io.IOException;
import java.util.Optional;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Befehl am Gerät: zeigt einen neuen Einrichtungscode, solange es noch kein Konto gibt. */
public final class Einrichtungsbefehl {

    /** So heißt er in der Befehlszeile. */
    public static final String NAME = "einrichtungscode";

    private static final int MINUTEN = 30;

    private Einrichtungsbefehl() {}

    /** @return ob es einen neuen Code gibt */
    public static boolean fuehreAus() throws IOException {
        return Geraetebefehl.fuehreAus(Einrichtungsbefehl::zeigeCode);
    }

    private static boolean zeigeCode(DataSource datenbank) {
        Optional<String> code = neuerCode(JdbcClient.create(datenbank));
        if (code.isEmpty()) {
            System.out.println("Die Wühlmaus ist schon eingerichtet. Melde dich im Browser an.");
            System.out.println("Passwort vergessen? Dann hilft der Befehl " + Zugangsbefehl.NAME + ".");
            return false;
        }
        System.out.println();
        System.out.println("Einrichtungscode:   " + code.get());
        System.out.println();
        System.out.println("Gib ihn im Browser ein, wenn du das erste Konto anlegst.");
        System.out.println("Er gilt " + MINUTEN + " Minuten und nur einmal. Frühere Codes gelten nicht mehr.");
        return true;
    }

    /** Leer, sobald es ein Konto gibt. Der Code selbst ist danach nirgends mehr nachzulesen. */
    static Optional<String> neuerCode(JdbcClient jdbc) {
        String code = Zufallsgeheimnis.neu();
        int neu = jdbc.sql("""
                        insert into einrichtungscode (kennung, gueltig_bis)
                        select ?, now() + make_interval(mins => ?) where not exists (select from person)
                        on conflict (einzig) do update
                          set kennung = excluded.kennung, gueltig_bis = excluded.gueltig_bis
                        """).params(Einrichtungscodes.kennung(code), MINUTEN).update();
        return neu == 1 ? Optional.of(code) : Optional.empty();
    }
}
