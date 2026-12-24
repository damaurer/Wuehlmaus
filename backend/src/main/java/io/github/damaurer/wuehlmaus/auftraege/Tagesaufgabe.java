package io.github.damaurer.wuehlmaus.auftraege;

import java.time.LocalTime;
import java.time.ZonedDateTime;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Wann eine tägliche Aufgabe zuletzt an der Reihe war und woran sie das erkennt. */
public final class Tagesaufgabe {

    private Tagesaufgabe() {}

    /**
     * Die Aufgabe beginnt erst wieder zu ihrer nächsten Uhrzeit, auch wenn sie in der Datenbank noch offen ist. Nur für
     * Befehle am Gerät, solange die Anwendung nicht läuft.
     */
    public static void lasseAus(JdbcClient jdbc, String art, LocalTime uhrzeit, ZonedDateTime jetzt) {
        jdbc.sql("""
                        update auftrag set zustand = 'fertig', beendet_am = now(), sperre = null, gesperrt_bis = null
                         where art = ? and zustand in ('bereit', 'laeuft')
                        """).param(art).update();
        jdbc.sql("""
                        insert into auftrag (art, vorrang, braucht_llm, einmalig, zustand, fruehestens_am, beendet_am)
                        values (?, ?, false, ?, 'fertig', now(), now()) on conflict (einmalig) do nothing
                        """)
                .params(art, NeuerAuftrag.NORMALER_VORRANG, kennzeichen(art, uhrzeit, jetzt))
                .update();
    }

    /** Enthält den Tag, deshalb entsteht je Tag nur ein Auftrag. */
    static String kennzeichen(String art, LocalTime uhrzeit, ZonedDateTime jetzt) {
        return art + ":" + letzterTermin(uhrzeit, jetzt).toLocalDate();
    }

    private static ZonedDateTime letzterTermin(LocalTime uhrzeit, ZonedDateTime jetzt) {
        ZonedDateTime heute = jetzt.toLocalDate().atTime(uhrzeit).atZone(jetzt.getZone());
        return heute.isAfter(jetzt)
                ? jetzt.toLocalDate().minusDays(1).atTime(uhrzeit).atZone(jetzt.getZone())
                : heute;
    }
}
