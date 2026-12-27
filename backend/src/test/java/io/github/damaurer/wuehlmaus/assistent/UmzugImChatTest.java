package io.github.damaurer.wuehlmaus.assistent;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.assistent.Funktionskatalog.Ergebnis;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

@SpringBootTest
@Import(Datenbankcontainer.class)
class UmzugImChatTest {

    @Autowired
    private Funktionskatalog katalog;

    @Autowired
    private JdbcClient jdbc;

    private Testdokumente daten;
    private UUID erika;

    @BeforeEach
    void legeAn() {
        daten = new Testdokumente(jdbc);
        erika = daten.person("Erika " + UUID.randomUUID());
    }

    @Test
    void sagtWerNochNichtsWeiss() {
        Ergebnis ohne = nimmAn("Ich ziehe bald um");
        assertThat(ohne.sprung()).isEqualTo(Sprungziel.UMZUG);
        assertThat(ohne.plan()).isNull();
        assertThat(Deutsch.von(ohne.text())).startsWith("Trag deine neue Anschrift");

        Zugriff.alsPerson(erika, () -> jdbc.sql("""
                        insert into angabenwechsel (person_id, anschrift, gueltig_ab)
                        values (?, 'Ahornweg 7, 12345 Musterstadt', date '2027-01-01')
                        """).param(erika).update());
        String amt = "Finanzamt " + UUID.randomUUID();
        UUID dokument = daten.dokument(daten.ordner(null), null);
        daten.aendere("insert into dokument_besitzer (dokument_id, person_id) values (?, ?)", dokument, erika);
        UUID absender = daten.neu("insert into absender (name) values (?) returning id", amt);
        daten.aendere("update dokument set absender_id = ? where id = ?", absender, dokument);

        Ergebnis ergebnis = nimmAn("Wem muss ich meine neue Adresse mitteilen?");
        assertThat(ergebnis.sprung()).isEqualTo(Sprungziel.UMZUG);
        assertThat(Deutsch.von(ergebnis.text())).contains("noch nichts von deiner Änderung");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Meine neue Anschrift ist Ahornweg 7, 12345 Musterstadt",
                "Wie lautet meine neue Adresse?",
                "Wann bin ich umgezogen?",
                "Was hat der Umzug gekostet?"
            })
    void anderesBleibtWieEsWar(String nachricht) {
        Ergebnis ergebnis = nimmAn(nachricht);
        assertThat(ergebnis == null ? null : ergebnis.sprung()).isNotEqualTo(Sprungziel.UMZUG);
    }

    private @Nullable Ergebnis nimmAn(String nachricht) {
        return Zugriff.alsPerson(erika, () -> katalog.nimmAn(erika, nachricht, null, List.of()));
    }
}
