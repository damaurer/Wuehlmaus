package io.github.damaurer.wuehlmaus.assistent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.aktionen.Plan;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.assistent.Funktionskatalog.Ergebnis;
import io.github.damaurer.wuehlmaus.assistent.Sprungziel.Steuerjahr;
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
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@Import(Datenbankcontainer.class)
class SteuermappeImChatTest {

    @Autowired
    private Funktionskatalog katalog;

    @Autowired
    private TransactionTemplate transaktion;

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
    void nenntSummenUndWasFehlt() {
        beleg("Spende vom Vorjahr", 2011, "Spendenbescheinigung über 20,00 EUR");
        assertThat(antwort("Zeig mir die Steuermappe 2012")).isEqualTo("In deiner Steuermappe 2012 ist noch nichts.");
        beleg("Malerarbeiten", 2012, "Handwerkerrechnung, Gesamtbetrag 1.234,50 EUR");

        Ergebnis ergebnis = nimmAn("Zeig mir die Steuermappe 2012");
        assertThat(Deutsch.von(ergebnis.text()))
                .startsWith("In deiner Steuermappe 2012 ist ein Beleg:\n\n"
                        + "Handwerker und Hilfen im Haushalt: 1.234,50 € aus einem Beleg\n\n")
                .endsWith("Ein Beleg fehlt vermutlich noch.");
        assertThat(ergebnis.sprung()).isEqualTo(Sprungziel.STEUERMAPPE);
        assertThat(ergebnis.angaben()).isEqualTo(new Steuerjahr(2012));

        assertThat(antwort("Welche Belege fehlen für die Steuererklärung 2012?"))
                .startsWith("Im Vergleich zum Vorjahr fehlt für 2012 vermutlich ein Beleg:")
                .contains("„Spende vom Vorjahr“");
        assertThat(antwort("Fehlt etwas in der Steuermappe 2013?"))
                .isEqualTo("Im Vergleich zum Vorjahr fehlt für 2013 kein Beleg.");
        assertThat(antwort("Öffne die Steuermappe 1950")).startsWith("Für dieses Jahr gibt es keine Steuermappe.");
    }

    @Test
    void nimmtErstNachDerKarteAufUndWiederHeraus() {
        UUID dokument = beleg("Fahrkarten", 2012, "Fahrkarten");
        String nummer = "Dokument " + daten.nummer(dokument);
        Plan<?> plan = nimmAn("Nimm " + nummer + " in die Steuermappe auf").plan();
        var zeile = plan.vorschau().aenderungen().getFirst();
        assertThat(Deutsch.von(zeile.nachher())).isEqualTo("in der Steuermappe 2012");
        assertThat(antwort("Steuermappe 2012")).startsWith("In deiner Steuermappe 2012 ist noch nichts.");

        fuehreAus(plan, true);
        assertThat(antwort("Steuermappe 2012")).contains("Sonstiges: 0,00 € aus einem Beleg, davon 1 ohne Betrag");
        assertThatThrownBy(() -> fuehreAus(plan, true)).isInstanceOf(Abgelehnt.class);

        fuehreAus(nimmAn("Nimm " + nummer + " wieder aus der Steuermappe").plan(), true);
        assertThat(antwort("Steuermappe 2012")).startsWith("In deiner Steuermappe 2012 ist noch nichts.");
    }

    @Test
    void fragtNachWennDasJahrOderDasDokumentFehlt() {
        UUID dokument = beleg("Fahrkarten", null, "Fahrkarten");
        Ergebnis ergebnis = nimmAn("Dokument " + daten.nummer(dokument) + " gehört in die Steuermappe");
        assertThat(ergebnis.plan()).isNull();
        assertThat(Deutsch.von(ergebnis.text())).startsWith("Ich weiß nicht, für welches Jahr „Fahrkarten“ zählt.");
        assertThat(nimmAn("Nimm Dokument 999999999 in die Steuermappe auf").plan())
                .isNull();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Was gehört in die Steuermappe?",
                "Wie hoch war meine Steuer 2024?",
                "Welche Belege vom Baumarkt habe ich?",
                "Was habe ich für die Steuererklärung bezahlt?"
            })
    void anderesBleibtEineFrage(String nachricht) {
        assertThat(nimmAn(nachricht)).isNull();
    }

    private UUID beleg(String titel, @Nullable Integer jahr, String text) {
        UUID dokument = daten.dokument(daten.ordner(null), null);
        String absender = "Absender " + dokument;
        daten.aendere("insert into absender (name) values (?)", absender);
        daten.aendere("insert into dokument_besitzer (dokument_id, person_id) values (?, ?)", dokument, erika);
        daten.aendere("""
                update dokument set titel = ?, jahr = cast(? as smallint), datum = make_date(?, 5, 1),
                                    absender_id = (select id from absender where name = ?),
                                    dokumenttyp_id = (select id from dokumenttyp where name = 'Rechnung')
                 where id = ?
                """, titel, jahr, jahr, absender, dokument);
        daten.aendere(
                "insert into seite (dokument_id, nr, text, gewinnung) values (?, 1, ?, 'struktur')", dokument, text);
        return dokument;
    }

    private void fuehreAus(Plan<?> plan, boolean hin) {
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            wechsle(plan, hin);
            return true;
        }));
    }

    private <A> void wechsle(Plan<A> plan, boolean hin) {
        if (hin) {
            plan.art().fuehreAus(erika, plan.angaben());
        } else {
            plan.art().nimmZurueck(erika, plan.angaben());
        }
    }

    private String antwort(String nachricht) {
        return Deutsch.von(nimmAn(nachricht).text());
    }

    private @Nullable Ergebnis nimmAn(String nachricht) {
        return Zugriff.alsPerson(erika, () -> katalog.nimmAn(erika, nachricht, null, List.of()));
    }
}
