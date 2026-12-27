package io.github.damaurer.wuehlmaus.mitteilungen;

import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.dokumente.Fassungen.Verschickte;
import io.github.damaurer.wuehlmaus.dokumente.Schreibenart;
import io.github.damaurer.wuehlmaus.mitteilungen.Mitteilungen.Mitteilungsstand;
import io.github.damaurer.wuehlmaus.versand.Versandfolge;
import java.time.Clock;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Wer schon Bescheid weiß, in der Tabelle {@code mitteilung}. Eine verschickte E-Mail vermerkt sie von selbst. */
@Component
class Mitteilungsstaende implements Versandfolge {

    record Vermerk(Mitteilungsstand stand, LocalDate am) {}

    private static final int SCHLUESSEL_HOECHSTENS = 300;

    private final JdbcClient jdbc;
    private final Clock uhr;

    Mitteilungsstaende(JdbcClient jdbc, Clock uhr) {
        this.jdbc = jdbc;
        this.uhr = uhr;
    }

    /** Nach dem Schlüssel des Empfängers. Wer fehlt, ist offen. */
    Map<String, Vermerk> zu(UUID ich) {
        Map<String, Vermerk> vermerke = new HashMap<>();
        jdbc.sql("select empfaenger, stand, am from mitteilung where person_id = ?")
                .param(ich)
                .query(satz -> {
                    vermerke.put(
                            satz.getString("empfaenger"),
                            new Vermerk(
                                    Mitteilungsstand.valueOf(
                                            satz.getString("stand").toUpperCase(Locale.ROOT)),
                                    satz.getObject("am", LocalDate.class)));
                });
        return vermerke;
    }

    /** Wirft {@link NichtGefunden}, wenn es gerade kein Vorhaben gibt. */
    void setze(UUID ich, String empfaenger, Mitteilungsstand stand) {
        if (empfaenger.isBlank() || empfaenger.length() > SCHLUESSEL_HOECHSTENS || !vermerke(ich, empfaenger, stand)) {
            throw new NichtGefunden();
        }
    }

    /** Auch das Offene steht da. Sonst gälte wieder, was unter einem früheren Schlüssel vermerkt ist. */
    private boolean vermerke(UUID ich, String empfaenger, Mitteilungsstand stand) {
        return jdbc.sql("""
                        insert into mitteilung (person_id, empfaenger, stand, am)
                        select person_id, ?, ?, ? from angabenwechsel where person_id = ?
                        on conflict (person_id, empfaenger) do update set stand = excluded.stand, am = excluded.am
                        """)
                        .params(empfaenger, stand.name().toLowerCase(Locale.ROOT), LocalDate.now(uhr), ich)
                        .update()
                > 0;
    }

    @Override
    public void verschickt(UUID ich, Verschickte fassung) {
        if (fassung.schreiben() != Schreibenart.AENDERUNG) {
            return;
        }
        String absender = jdbc.sql(
                        "select a.name from dokument d join absender a on a.id = d.absender_id where d.id = ?")
                .param(fassung.dokument())
                .query(String.class)
                .optional()
                .orElse(null);
        vermerke(
                ich,
                absender == null
                        ? Empfaengersuche.ohneAbsender(fassung.dokument())
                        : Empfaengersuche.vonAbsender(absender),
                Mitteilungsstand.VERSCHICKT);
    }
}
