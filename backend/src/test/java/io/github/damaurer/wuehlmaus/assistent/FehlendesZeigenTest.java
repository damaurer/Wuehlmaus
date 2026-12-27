package io.github.damaurer.wuehlmaus.assistent;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.assistent.Funktionskatalog.Ergebnis;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

@SpringBootTest
@Import(Datenbankcontainer.class)
class FehlendesZeigenTest {

    @Autowired
    private Funktionskatalog katalog;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private Clock uhr;

    private Testdokumente daten;
    private UUID erika;
    private UUID neuestes;

    @BeforeEach
    void legeAn() {
        daten = new Testdokumente(jdbc);
        erika = daten.person("Erika " + UUID.randomUUID());
        // Ohne Regel kümmern sich alle um alles, auch um das aus anderen Tests.
        aendere("update dokument set absender_id = null");
        aendere("delete from erechnung");
        aendere("insert into absender (name) values ('Hamsterbank') on conflict do nothing");
        for (int monate : new int[] {5, 4, 3, 1}) {
            neuestes = daten.dokument(daten.ordner(null), null);
            aendere("""
                    update dokument set absender_id = (select id from absender where name = 'Hamsterbank'), datum = ?,
                                        dokumenttyp_id = (select id from dokumenttyp where name = 'Kontoauszug')
                     where id = ?
                    """, LocalDate.now(uhr).minusMonths(monate).plusDays(10), neuestes);
        }
    }

    @AfterEach
    void raeumeAuf() {
        aendere("delete from erwartung");
        aendere("update dokument set absender_id = null");
    }

    @Test
    void nenntWasFehlt() {
        assertThat(antwort("Welche Dokumente fehlen?"))
                .isEqualTo(
                        "Ich achte noch auf keine regelmäßigen Dokumente. Eines kommt aber regelmäßig. Soll ich darauf achten?");
        aendere("insert into erwartung (dokument_id, wunsch, rhythmus) values (?, 'erinnern', 'monat')", neuestes);

        Ergebnis ergebnis = frage("Fehlt ein Kontoauszug?");
        assertThat(Deutsch.von(ergebnis.text()))
                .startsWith("Ein erwartetes Dokument fehlt:\n\nKontoauszug von „Hamsterbank“, etwa vom ")
                .contains(DateTimeFormatter.ofPattern(".MM.yyyy")
                        .format(LocalDate.now(uhr).minusMonths(2).plusDays(10)))
                .endsWith("Zuletzt kam Dokument %d.".formatted(daten.nummer(neuestes)));
        assertThat(ergebnis.sprung()).isEqualTo(Sprungziel.REGELMAESSIG);
        assertThat(antwort("Fehlen noch Rechnungen?"))
                .isEqualTo("Auf Dokumente dieser Art achte ich noch nicht: Rechnung."
                        + " Sobald etwas in gleichem Abstand kommt, schlage ich es vor.");

        aendere(
                "update erwartung set entfallen = array[?]",
                LocalDate.now(uhr).minusMonths(2).plusDays(10));
        assertThat(antwort("Welche Kontoauszüge fehlen?"))
                .isEqualTo("Es fehlt nichts von dem, worauf ich achte (Kontoauszug).");
    }

    private String antwort(String nachricht) {
        return Deutsch.von(frage(nachricht).text());
    }

    private Ergebnis frage(String nachricht) {
        return Zugriff.alsPerson(erika, () -> katalog.nimmAn(erika, nachricht, null, List.of()));
    }

    private void aendere(String befehl, Object... werte) {
        Zugriff.alsDienst(() -> jdbc.sql(befehl).params(werte).update());
    }
}
