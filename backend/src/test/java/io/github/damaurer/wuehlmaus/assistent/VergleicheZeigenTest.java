package io.github.damaurer.wuehlmaus.assistent;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.assistent.Funktionskatalog.Ergebnis;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import java.time.Clock;
import java.time.LocalDate;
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
class VergleicheZeigenTest {

    @Autowired
    private Funktionskatalog katalog;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private Clock uhr;

    private Testdokumente daten;
    private UUID erika;

    @BeforeEach
    void legeAn() {
        daten = new Testdokumente(jdbc);
        erika = daten.person("Erika " + UUID.randomUUID());
        // Ohne Regel kümmern sich alle um alles, auch um das aus anderen Tests.
        aendere("update dokument set absender_id = null, dokumenttyp_id = null");
        aendere("delete from erechnung");
        aendere("delete from fakt where art = 'vertrag'");
        aendere("insert into absender (name) values ('Hausverwaltung Hamster') on conflict do nothing");
    }

    @AfterEach
    void raeumeAuf() {
        aendere("update dokument set absender_id = null");
    }

    @Test
    void sagtWasTeurerGewordenIst() {
        assertThat(Deutsch.von(frage("Was ist teurer geworden?").text()))
                .isEqualTo("Mir ist nichts aufgefallen, was deutlich teurer oder günstiger ist als vorher.");
        assertThat(Deutsch.von(frage("Welche Preiserhöhungen gab es?").text())).contains("keine Preiserhöhung");
        int jahr = LocalDate.now(uhr).getYear() - 1;
        long vorher = abrechnung(jahr - 1, "Heizung und Warmwasser 1.000,00 EUR\nAufzug 200,00 EUR");
        long jetzt = abrechnung(jahr, "Heizung und Warmwasser 1.300,00 EUR\nAufzug 200,00 EUR");

        String heizung = titel(jetzt) + ", Heizung und Warmwasser: 1.300,00 € statt 1.000,00 €, 30 % mehr."
                + " Das steht in Dokument %d und Dokument %d.".formatted(jetzt, vorher);
        Ergebnis ergebnis = frage("Was ist teurer als im Vorjahr?");
        assertThat(Deutsch.von(ergebnis.text())).isEqualTo("Das ist mir aufgefallen:\n\n" + heizung);
        assertThat(ergebnis.sprung()).isEqualTo(Sprungziel.VERGLEICH);
        for (String nachricht : List.of(
                "Sind die Heizkosten gestiegen?",
                "Vergleiche die Heizkosten mit dem Vorjahr",
                "Sind unsere Heizkosten höher als letztes Jahr?")) {
            assertThat(Deutsch.von(frage(nachricht).text())).as(nachricht).endsWith(heizung);
        }
        assertThat(Deutsch.von(
                        frage("Vergleiche den Aufzug mit dem vom Vorjahr").text()))
                .contains("Aufzug: 200,00 € statt 200,00 €. Das");
        // Dazu steht nichts nebeneinander, also sucht die App in den Dokumenten.
        assertThat(frage("Ist die Miete gestiegen?")).isNull();
        assertThat(frage("Ist der Gärtner höher als im Vorjahr?")).isNull();
    }

    @Test
    void nenntZurSummeDenPostenDerAmStaerkstenAbweicht() {
        int jahr = LocalDate.now(uhr).getYear() - 1;
        abrechnung(jahr - 1, "Aufzug 200,00 EUR\nHeizung 1.000,00 EUR\nGesamtkosten 1.200,00 EUR");
        abrechnung(jahr, "Aufzug 230,00 EUR\nHeizung 1.300,00 EUR\nGesamtkosten 1.530,00 EUR");

        assertThat(Deutsch.von(frage("Was ist teurer geworden?").text()))
                .startsWith("Das ist mir aufgefallen:")
                .containsSubsequence("Gesamtkosten: 1.530,00 €", "28 % mehr", "Heizung: 1.300,00 €", "30 % mehr")
                .doesNotContain("Aufzug");
    }

    private String titel(long nummer) {
        return Zugriff.alsDienst(() -> jdbc.sql("select titel from dokument where nummer = ?")
                .param(nummer)
                .query(String.class)
                .single());
    }

    private long abrechnung(int jahr, String werte) {
        UUID dokument = daten.dokument(daten.ordner(null), null);
        aendere("insert into dokument_besitzer (dokument_id, person_id) values (?, ?)", dokument, erika);
        aendere(
                "update dokument set absender_id = (select id from absender where name = 'Hausverwaltung Hamster') where id = ?",
                dokument);
        aendere(
                "insert into seite (dokument_id, nr, text, gewinnung) values (?, 1, ?, 'textebene')",
                dokument,
                "Betriebskostenabrechnung " + jahr + "\n" + werte);
        return daten.nummer(dokument);
    }

    private Ergebnis frage(String nachricht) {
        return Zugriff.alsPerson(erika, () -> katalog.nimmAn(erika, nachricht, null, List.of()));
    }

    private void aendere(String befehl, Object... werte) {
        Zugriff.alsDienst(() -> jdbc.sql(befehl).params(werte).update());
    }
}
