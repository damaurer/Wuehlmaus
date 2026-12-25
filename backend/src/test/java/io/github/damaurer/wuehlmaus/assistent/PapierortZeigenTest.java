package io.github.damaurer.wuehlmaus.assistent;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.assistent.Funktionskatalog.Ergebnis;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Papieroriginale;
import io.github.damaurer.wuehlmaus.dokumente.Papieroriginale.Originalzustand;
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
class PapierortZeigenTest {

    @Autowired
    private Funktionskatalog katalog;

    @Autowired
    private Papieroriginale originale;

    @Autowired
    private JdbcClient jdbc;

    private Testdokumente daten;
    private UUID erika;
    private UUID ort;

    @BeforeEach
    void legeAn() {
        daten = new Testdokumente(jdbc);
        erika = daten.person("Erika");
        ort = daten.ort("Haus " + UUID.randomUUID(), "Arbeitszimmer", "Schrank 2", "Ordner 5");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Wo liegt der Mietvertrag?",
                "Wo ist mein Mietvertrag Gartenweg?",
                "wo finde ich das original vom mietvertrag",
                "Wo liegt das Original des Mietvertrags?",
                "Kannst du mir sagen, wo der Mietvertrag abgeheftet ist?",
                "In welchem Schrank liegt der Mietvertrag?",
                "In welchem Ordner ist der Mietvertrag abgeheftet?",
                "Wo habe ich den Mietvertrag auf Papier?",
                "Wo liegt das Original vom Gartenweg?"
            })
    void nenntRaumSchrankUndOrdner(String frage) {
        UUID vertrag = dokument("Mietvertrag Gartenweg");
        originale.gibAn(erika, vertrag, Originalzustand.BESTAETIGT, ort);
        Ergebnis ergebnis = frage(frage);
        assertThat(ergebnis).isNotNull();
        assertThat(Deutsch.von(ergebnis.text()))
                .contains("„Mietvertrag Gartenweg“ liegt hier: Haus ")
                .endsWith(" › Arbeitszimmer › Schrank 2 › Ordner 5.");
        assertThat(ergebnis.gezeigt()).extracting(d -> d.id()).containsExactly(vertrag);
    }

    @Test
    void sagtAuchWennEsKeinenOrtGibt() {
        UUID brief = dokument("Brief");
        String frage = "Wo liegt Dokument " + daten.nummer(brief) + "?";
        assertThat(antwort(frage)).contains("nicht erfasst");
        originale.gibAn(erika, brief, Originalzustand.NUR_DIGITAL, null);
        assertThat(antwort(frage)).isEqualTo("„Brief“ gibt es nur digital.");
        originale.gibAn(erika, brief, Originalzustand.VERNICHTET, null);
        assertThat(antwort(frage)).contains("vernichtet");
        setze(brief, "'zugewiesen', '" + ort + "', null, null");
        assertThat(antwort(frage)).contains("bestätigt hat es noch niemand: Haus");
        setze(brief, "'entliehen', '" + ort + "', 'Steuerberaterin', current_date");
        assertThat(antwort(frage)).contains("entliehen an Steuerberaterin");
    }

    @Test
    void passenMehrereStehtBeiJedemSeinOrt() {
        originale.gibAn(erika, dokument("Rechnung Strom"), Originalzustand.BESTAETIGT, ort);
        originale.gibAn(erika, dokument("Rechnung Gas"), Originalzustand.NUR_DIGITAL, null);
        assertThat(antwort("Wo liegt die Rechnung?"))
                .contains("„Rechnung Strom“ liegt hier")
                .contains("„Rechnung Gas“ gibt es nur digital");
    }

    @Test
    void verborgenesKlingtWieUnbekanntes() {
        UUID geheim = dokument("Mietvertrag geheim");
        originale.gibAn(erika, geheim, Originalzustand.BESTAETIGT, ort);
        long nummer = daten.nummer(geheim);
        daten.beschraenkeDokument(geheim, daten.person("Max"));
        assertThat(frage("Wo liegt Dokument " + nummer + "?")).isEqualTo(frage("Wo liegt Dokument 999999999?"));
        assertThat(frage("Wo liegt das Original vom Mietvertrag geheim?")).isNull();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Wo liegt die Wohnung?",
                "Wo ist der Zählerstand?",
                "Wo finde ich meine Steuernummer?",
                "Wo liegt das Original der Heiratsurkunde?",
                "Wo wohnt Max?"
            })
    void sonstBleibtEsEineFrage(String frage) {
        dokument("Mietvertrag Wohnung Gartenweg");
        assertThat(frage(frage)).isNull();
    }

    private String antwort(String frage) {
        return Deutsch.von(frage(frage).text());
    }

    private @Nullable Ergebnis frage(String nachricht) {
        return Zugriff.alsPerson(erika, () -> katalog.nimmAn(erika, nachricht, null, List.of()));
    }

    /** Was erst andere Teile der App einstellen. */
    private void setze(UUID dokument, String werte) {
        Zugriff.alsDienst(() -> {
            jdbc.sql("delete from original where dokument_id = ?")
                    .param(dokument)
                    .update();
            return jdbc.sql("insert into original (dokument_id, zustand, ort_id, entliehen_an, entliehen_seit)"
                            + " values (?, " + werte + ")")
                    .param(dokument)
                    .update();
        });
    }

    private UUID dokument(String titel) {
        UUID neu = daten.dokument(daten.ordner(null), null);
        Zugriff.alsDienst(() -> {
            jdbc.sql("insert into dokument_besitzer values (?, ?)")
                    .params(neu, erika)
                    .update();
            return jdbc.sql("update dokument set titel = ? where id = ?")
                    .params(titel, neu)
                    .update();
        });
        return neu;
    }
}
