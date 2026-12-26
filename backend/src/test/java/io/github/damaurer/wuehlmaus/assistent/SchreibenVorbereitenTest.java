package io.github.damaurer.wuehlmaus.assistent;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.assistent.Funktionskatalog.Ergebnis;
import io.github.damaurer.wuehlmaus.assistent.Sprungziel.Schreibenziel;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Schreibenart;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@Import(Datenbankcontainer.class)
class SchreibenVorbereitenTest {

    @Autowired
    private Funktionskatalog katalog;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper json;

    private Testdokumente daten;
    private UUID erika;
    private UUID strom;
    private UUID handy;

    @BeforeEach
    void legeAn() {
        daten = new Testdokumente(jdbc);
        erika = daten.person("Erika " + UUID.randomUUID());
        // Gemeinsame Verträge aus anderen Tests passten vielleicht auch.
        daten.aendere("delete from fakt where art = 'vertrag'");
        strom = vertrag("Stromlieferung Zuhause", "Stadtwerke Musterstadt");
        handy = vertrag("Mobilfunk mit Handy", "Funknetz GmbH");
    }

    @ParameterizedTest
    @CsvSource({
        "Kündige den Stromvertrag, KUENDIGUNG",
        "Kannst du bitte den Vertrag bei den Stadtwerken kündigen?, KUENDIGUNG",
        "Bereite die Kündigung für den Stromvertrag vor, KUENDIGUNG",
        "Schreib mir eine Kündigung für die Stadtwerke, KUENDIGUNG",
        "Teile den Stadtwerken meine neue Anschrift mit, AENDERUNG",
        "Schreib eine Reklamation an die Stadtwerke, REKLAMATION"
    })
    void fuehrtZumEntwurf(String nachricht, Schreibenart art) {
        Ergebnis ergebnis = frage(nachricht);
        assertThat(ergebnis.sprung()).isEqualTo(Sprungziel.SCHREIBEN);
        assertThat(ergebnis.angaben()).isEqualTo(new Schreibenziel(daten.nummer(strom), art));
        assertThat(ergebnis.plan()).isNull();
        assertThat(Sprungziel.aus("schreiben", json.writeValueAsString(ergebnis.angaben()), json)
                        .adresse())
                .isEqualTo("/dokumente/" + daten.nummer(strom) + "/schreiben/" + art.gespeichert());
    }

    @Test
    void fragtNachWennNichtFeststehtWelcher() {
        vertrag("Strom im Garten", "Andere Werke");
        assertThat(frage("Kündige den Stromvertrag").text().schluessel()).isEqualTo("chat.dokument.welches");
        Ergebnis unbekannt = frage("Kündige das Fitnessstudio");
        assertThat(unbekannt.text().schluessel()).isEqualTo("chat.schreiben.keinVertrag");
        assertThat(unbekannt.sprung()).isEqualTo(Sprungziel.VERTRAEGE);
        assertThat(frage("Kündige den Vertrag").text().schluessel()).isEqualTo("chat.schreiben.keinVertrag");
        assertThat(frage("Kündige den Vertrag in Dokument " + daten.nummer(handy))
                        .angaben())
                .isEqualTo(new Schreibenziel(daten.nummer(handy), Schreibenart.KUENDIGUNG));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Wie kann ich den Stromvertrag kündigen?",
                "Bis wann kann ich den Stromvertrag kündigen?",
                "Kann man mir kündigen?",
                "Ich möchte wissen, wann ich den Stromvertrag kündigen kann",
                "Was steht in der Kündigung vom Vermieter?"
            })
    void eineFrageBleibtEine(String nachricht) {
        assertThat(frage(nachricht)).isNull();
    }

    private Ergebnis frage(String nachricht) {
        return Zugriff.alsPerson(erika, () -> katalog.nimmAn(erika, nachricht, null, List.of()));
    }

    private UUID vertrag(String titel, String absender) {
        UUID dokument = daten.dokument(daten.ordner(null), null);
        daten.aendere("update dokument set titel = ?, gemeinsam = false where id = ?", titel, dokument);
        daten.aendere("insert into dokument_besitzer (dokument_id, person_id) values (?, ?)", dokument, erika);
        daten.aendere("insert into absender (name) values (?) on conflict do nothing", absender);
        daten.aendere(
                "update dokument set absender_id = (select id from absender where name = ?) where id = ?",
                absender,
                dokument);
        daten.aendere("insert into vertragsdokument (dokument_id, zuordnung) values (?, 'eigener')", dokument);
        return dokument;
    }
}
