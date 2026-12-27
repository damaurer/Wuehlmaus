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
class NotfallmappeImChatTest {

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
    void sagtWasDarinStehtUndFuehrtHin() {
        dokument("Vorsorgevollmacht", false);
        Ergebnis ohne = nimmAn("Ich möchte eine Notfallmappe einrichten");
        assertThat(ohne.sprung()).isEqualTo(Sprungziel.NOTFALLMAPPE);
        assertThat(Deutsch.von(ohne.text()))
                .startsWith("Du hast noch keine Notfallmappe")
                .doesNotContain("Vollmacht:");

        Zugriff.alsPerson(
                erika,
                () -> jdbc.sql("insert into notfallmappe (person_id) values (?)")
                        .param(erika)
                        .update());
        dokument("Testament", true);
        Ergebnis ergebnis = nimmAn("Was steht in meiner Notfallmappe?");
        assertThat(ergebnis.sprung()).isEqualTo(Sprungziel.NOTFALLMAPPE);
        assertThat(ergebnis.plan()).isNull();
        // Wie das Beschränkte heißt, steht nur auf der Seite.
        assertThat(Deutsch.von(ergebnis.text()))
                .contains("Vollmachten und Verfügungen", "beschränkt")
                .doesNotContain("Testament");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Wo ist die Notfallmappe vom Kindergarten?",
                "Welche Vollmachten habe ich?",
                "Was kostet eine Notfallmappe?"
            })
    void anderesBleibtEineFrage(String nachricht) {
        assertThat(nimmAn(nachricht)).isNull();
    }

    private void dokument(String titel, boolean beschraenkt) {
        UUID dokument = daten.dokument(daten.ordner(null), null);
        daten.aendere("insert into dokument_besitzer (dokument_id, person_id) values (?, ?)", dokument, erika);
        daten.aendere("update dokument set titel = ? where id = ?", titel, dokument);
        if (beschraenkt) {
            daten.beschraenkeDokument(dokument, erika);
        }
    }

    private @Nullable Ergebnis nimmAn(String nachricht) {
        return Zugriff.alsPerson(erika, () -> katalog.nimmAn(erika, nachricht, null, List.of()));
    }
}
