package io.github.damaurer.wuehlmaus.assistent;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.aktionen.Vorschau.Aenderung;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Funktionskatalog.Ergebnis;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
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

@SpringBootTest
@Import(Datenbankcontainer.class)
class AngabenImChatTest {

    @Autowired
    private Funktionskatalog katalog;

    @Autowired
    private JdbcClient jdbc;

    private UUID erika;

    @BeforeEach
    void legeAn() {
        erika = new Testdokumente(jdbc).person("Erika " + UUID.randomUUID());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            Meine neue Anschrift ist Ahornweg 7, 12345 Musterstadt.          | Ahornweg 7, 12345 Musterstadt |
            Meine neue Adresse: Ahornweg 7, 12345 Musterstadt ab 1.3.2027    | Ahornweg 7, 12345 Musterstadt | 01.03.2027
            Ab dem 1. März 2027 ist meine Anschrift Ahornweg 7, 12345 Musterstadt | Ahornweg 7, 12345 Musterstadt | 01.03.2027
            Ich wohne seit 1.3.2020 in der Musterstraße 5, 12345 Musterstadt | Musterstraße 5, 12345 Musterstadt | 01.03.2020
            Bitte ändere meine IBAN auf DE02120300000000202051               | DE02 1203 0000 0000 2020 51   |
            Kannst du bitte meine Handynummer auf 030 23125 110 ändern?      | 030 23125 110                 |
            Mein Geburtstag ist am 14.3.1986                                 | 14.03.1986                    |
            Trag meine Steuernummer 12/345/67890 ein                         | 12/345/67890                  |
            """)
    void bereitetNurEineKarteVor(String nachricht, String wert, String ab) {
        Ergebnis ergebnis = frage(nachricht);
        assertThat(ergebnis).isNotNull();
        assertThat(ergebnis.plan()).as(Deutsch.von(ergebnis.text())).isNotNull();
        List<Aenderung> aenderungen = ergebnis.plan().vorschau().aenderungen();
        assertThat(aenderungen.getFirst().nachher()).isEqualTo(Text.von("allgemein.wortlaut", "text", wert));
        assertThat(aenderungen).hasSize(ab == null ? 1 : 2);
        if (ab != null) {
            assertThat(aenderungen.getLast().nachher()).isEqualTo(Text.von("allgemein.wortlaut", "text", ab));
        }
        assertThat(Zugriff.<Integer, RuntimeException>alsDienst(
                        () -> jdbc.sql("select count(*) from stammdatum where person_id = ?")
                                .param(erika)
                                .query(Integer.class)
                                .single()))
                .isZero();
    }

    @Test
    void zeilenEinerAnschriftGehoerenZusammen() {
        assertThat(frage("Meine neue Anschrift ist:\nAhornweg 7\n12345 Musterstadt")
                        .plan()
                        .vorschau()
                        .aenderungen()
                        .getFirst()
                        .nachher())
                .isEqualTo(Text.von("allgemein.wortlaut", "text", "Ahornweg 7, 12345 Musterstadt"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Meine Anschrift ist falsch",
                "Meine Steuernummer ist auf dem Bescheid von 2024",
                "Meine Kontonummer 1234567890, wo steht die?",
                "Die Adresse der Hausverwaltung ist Lindenallee 44, 12345 Musterstadt",
                "Annas Anschrift ist Ahornweg 7, 12345 Musterstadt",
                "Mein Geburtsort ist wichtig",
                "Wie lautet meine Anschrift?",
                "Wie lautet meine Steuernummer?",
                "Ich wohne jetzt woanders"
            })
    void imZweifelIstEsEineFrage(String nachricht) {
        assertThat(frage(nachricht)).isNull();
    }

    @Test
    void wasNichtGehtSagtDieApp() {
        Ergebnis ergebnis = frage("Meine IBAN ist DE03 1203 0000 0000 2020 51");
        assertThat(ergebnis.plan()).isNull();
        assertThat(Deutsch.von(ergebnis.text())).contains("Prüfziffer");
    }

    @Test
    void nenntNurDieEigenen() {
        assertThat(Deutsch.von(frage("Zeig mir meine Angaben").text())).startsWith("Du hast noch nichts");
        Zugriff.alsDienst(() -> jdbc.sql("""
                        insert into stammdatum (person_id, art, wert, vergleichswert, herkunft, gueltig_bis)
                        values (?, 'anschrift', 'Ahornweg 7, 12345 Musterstadt', 'X', 'eingabe', null),
                               (?, 'ausweisnummer', 'L01X00T47', 'L01X00T47', 'eingabe', date '2020-01-01')
                        """).params(erika, erika).update());
        Ergebnis alle = frage("Zeig mir meine Angaben");
        assertThat(Deutsch.von(alle.text())).isEqualTo("""
                Das hast du angegeben:

                Anschrift: Ahornweg 7, 12345 Musterstadt
                Nummer des Personalausweises: L01X00T47 (abgelaufen)""");
        assertThat(alle.sprung()).isEqualTo(Sprungziel.ANGABEN);
        assertThat(Deutsch.von(frage("Wie lautet meine Adresse?").text()))
                .isEqualTo("Anschrift: Ahornweg 7, 12345 Musterstadt");
    }

    @Test
    void ohneEigeneAngabeNenntSieDieAusDemNeuestenDokument() {
        var daten = new Testdokumente(jdbc);
        UUID alt = brief(daten, "Ahornweg 7, 12345 Musterstadt", "2020-01-01");
        UUID neu = brief(daten, "Birkenallee 12, 12346 Musterstadt", "2024-01-01");
        Ergebnis ergebnis = frage("Wie lautet meine Anschrift?");
        assertThat(Deutsch.von(ergebnis.text()))
                .isEqualTo("Anschrift: Birkenallee 12, 12346 Musterstadt. So steht es im Dokument.");
        assertThat(ergebnis.gezeigt()).extracting(Dokument::id).containsExactly(neu);

        daten.aendere("update dokument set datum = '2024-01-01' where id = ?", alt);
        ergebnis = frage("Wie lautet meine Anschrift?");
        assertThat(Deutsch.von(ergebnis.text())).endsWith("Prüfe, was stimmt.");
        // Der Text nennt beide. Sieht die Person eines davon nicht mehr, muss er verschwinden.
        assertThat(ergebnis.genannt()).extracting(Dokument::id).containsExactlyInAnyOrder(alt, neu);
    }

    private UUID brief(Testdokumente daten, String anschrift, String datum) {
        UUID dokument = daten.dokument(daten.ordner(null), null);
        daten.aendere("update dokument set datum = ?::date where id = ?", datum, dokument);
        daten.aendere("insert into dokument_besitzer (dokument_id, person_id) values (?, ?)", dokument, erika);
        daten.aendere("insert into seite (dokument_id, nr, text, gewinnung) values (?, 1, 'x', 'textebene')", dokument);
        daten.aendere("""
                insert into fakt (dokument_id, seite, anfang, ende, art, wert, vergleichswert, pruefung, fremd, person_id)
                values (?, 1, 0, 1, 'anschrift', ?, upper(?), 'text', false, ?)
                """, dokument, anschrift, anschrift, erika);
        return dokument;
    }

    private Ergebnis frage(String nachricht) {
        return Zugriff.alsPerson(erika, () -> katalog.nimmAn(erika, nachricht, null, List.of()));
    }
}
