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
class FormularZeigenTest {

    @Autowired
    private Funktionskatalog katalog;

    @Autowired
    private JdbcClient jdbc;

    private Testdokumente daten;
    private UUID jonas;
    private UUID antrag;

    @BeforeEach
    void legeAn() {
        daten = new Testdokumente(jdbc);
        jonas = daten.person("Jonas Beispiel");
        antrag = daten.dokument(daten.ordner(null), null);
        daten.aendere("update dokument set titel = 'Betreuungsantrag', gemeinsam = false where id = ?", antrag);
        daten.aendere("insert into dokument_besitzer (dokument_id, person_id) values (?, ?)", antrag, jonas);
        daten.aendere("""
                insert into formular (dokument_id, sha256, gesperrt, unvollstaendig, text, zugeordnet, zugeordnet_am)
                values (?, sha256('x'), false, false, '', true, now())
                """, antrag);
        daten.aendere("""
                insert into formularfeld (dokument_id, nr, seite, art, beschriftung, angabe)
                values (?, 1, 1, 'text', 'Name', 'name'), (?, 2, 1, 'text', 'Beruf', null)
                """, antrag, antrag);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Fülle den Betreuungsantrag aus",
                "Füll mir bitte Dokument %d aus",
                "Kannst du Dokument %d für mich ausfüllen?",
                "Zeig mir den Betreuungsantrag ausgefüllt",
                "Zeig mir das ausgefüllte Formular zu Dokument %d"
            })
    void fuehrtZumAusgefuelltenFormular(String auftrag) {
        Ergebnis ergebnis = frage(jonas, auftrag.formatted(daten.nummer(antrag)));
        assertThat(ergebnis).isNotNull();
        assertThat(Deutsch.von(ergebnis.text()))
                .startsWith("1 Feld habe ich mit deinen Angaben ausgefüllt. 1 Feld ist noch offen.");
        assertThat(ergebnis.gezeigt()).extracting(d -> d.id()).containsExactly(antrag);
    }

    @Test
    void sagtWennEsJemandAnderenBetrifftOderKeinFormularIst() {
        UUID mira = daten.person("Mira Beispiel");
        String auftrag = "Fülle Dokument " + daten.nummer(antrag) + " aus";
        assertThat(antwort(mira, auftrag)).startsWith("Dieses Formular betrifft Jonas Beispiel.");
        daten.aendere("update formular set zugeordnet = false where dokument_id = ?", antrag);
        assertThat(antwort(jonas, auftrag)).contains("noch nicht nachgesehen", "LLM");
        daten.aendere("update formular set gesperrt = true where dokument_id = ?", antrag);
        assertThat(antwort(jonas, auftrag)).contains("lässt sich nicht ausfüllen");
        daten.aendere("delete from formular where dokument_id = ?", antrag);
        assertThat(antwort(jonas, auftrag)).contains("keine Felder");
        daten.beschraenkeDokument(antrag, jonas);
        assertThat(frage(mira, auftrag)).isEqualTo(frage(mira, "Fülle Dokument 999999999 aus"));
    }

    private String antwort(UUID ich, String auftrag) {
        return Deutsch.von(frage(ich, auftrag).text());
    }

    private @Nullable Ergebnis frage(UUID ich, String frage) {
        return Zugriff.alsPerson(ich, () -> katalog.nimmAn(ich, frage, null, List.of()));
    }
}
