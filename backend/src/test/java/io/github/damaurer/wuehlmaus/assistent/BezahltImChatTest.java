package io.github.damaurer.wuehlmaus.assistent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.aktionen.Plan;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.assistent.Funktionskatalog.Ergebnis;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/** Rechnungen im Chat bezahlen und abhaken. */
@SpringBootTest
@Import(Datenbankcontainer.class)
class BezahltImChatTest {

    @Autowired
    private Funktionskatalog katalog;

    @Autowired
    private TransactionTemplate transaktion;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private Clock uhr;

    private final List<UUID> angelegt = new ArrayList<>();
    private Testdokumente daten;
    private UUID erika;

    @BeforeEach
    void legeAn() {
        daten = new Testdokumente(jdbc);
        erika = daten.person("Erika " + UUID.randomUUID());
    }

    @AfterEach
    void raeumeAuf() {
        aendere("delete from fakt where dokument_id = any (?)", (Object) angelegt.toArray(UUID[]::new));
    }

    @Test
    void haktErstNachDerKarteAb() {
        UUID rechnung = rechnung("Reifenwechsel");
        rechnung("Heizung");
        String nummer = "Dokument " + daten.nummer(rechnung);
        assertThat(nimmAn("Ich habe die Rechnung für den Reifenwechsel gestern bezahlt")
                        .plan()
                        .dokumente())
                .containsExactly(rechnung);
        Plan<?> plan = nimmAn(nummer + " ist bezahlt").plan();
        var zeile = plan.vorschau().aenderungen().getFirst();
        assertThat(Deutsch.von(zeile.vorher())).startsWith("offen, Zahlbar bis: ");
        assertThat(Deutsch.von(zeile.nachher())).isEqualTo("bezahlt");
        assertThat(offene()).contains("Reifenwechsel", "Heizung");

        fuehreAus(plan, true);
        assertThat(offene()).contains("Heizung").doesNotContain("Reifenwechsel");
        assertThat(Deutsch.von(nimmAn(nummer + " ist bezahlt").text()))
                .isEqualTo("„Reifenwechsel“ ist schon als bezahlt gekennzeichnet.");
        assertThatThrownBy(() -> fuehreAus(plan, true)).isInstanceOf(Abgelehnt.class);

        fuehreAus(plan, false);
        assertThat(offene()).contains("Reifenwechsel");
    }

    @Test
    void fragtNachWennMehrereOffenSind() {
        rechnung("Strom Januar");
        rechnung("Strom Februar");
        Ergebnis ergebnis = nimmAn("Ich habe die Rechnung für Strom bezahlt");
        assertThat(ergebnis.plan()).isNull();
        assertThat(Deutsch.von(ergebnis.text())).contains("Strom Januar", "Strom Februar");
    }

    @Test
    void ohneTagZumBezahlenIstNichtsAbzuhaken() {
        UUID brief = dokument("Brief");
        assertThat(Deutsch.von(nimmAn("Markiere Dokument " + daten.nummer(brief) + " als bezahlt")
                        .text()))
                .startsWith("In „Brief“ habe ich keinen Tag zum Bezahlen gefunden.");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Habe ich die Miete bezahlt?",
                "Ist die Rechnung bezahlt?",
                "Wann habe ich die Miete bezahlt?",
                "Ich habe die Miete bezahlt",
                "Ich möchte die Miete bezahlen",
                "Was muss ich für Strom bezahlen?"
            })
    void anderesBleibtEineFrage(String nachricht) {
        dokument("Mieterhöhung für Miete und Strom");
        assertThat(nimmAn(nachricht)).isNull();
    }

    @Test
    void nenntWasZuUeberweisenIst() {
        UUID rechnung = rechnung("Reifenwechsel");
        String frage = "Zeig mir den GiroCode für Dokument " + daten.nummer(rechnung);
        assertThat(Deutsch.von(nimmAn(frage).text())).startsWith("In „Reifenwechsel“ habe ich kein Konto gefunden");

        fakt(rechnung, "iban", null, "DE02120300000000202051", "pruefziffer");
        fakt(rechnung, "betrag", "Zahlbetrag", "1234.50", "text");
        Ergebnis ergebnis = nimmAn(frage);
        assertThat(Deutsch.von(ergebnis.text()))
                .contains("\nIBAN: DE02 1203 0000 0000 2020 51\nBetrag: 1.234,50 €\n")
                // Wer das Geld bekommt, steht nirgends.
                .endsWith("danach bekommst du dort den GiroCode.");
        assertThat(ergebnis.gezeigt()).extracting(d -> d.id()).containsExactly(rechnung);
        assertThat(nimmAn("Ich möchte die Rechnung für den Reifenwechsel bezahlen")
                        .gezeigt())
                .hasSize(1);

        fuehreAus(
                nimmAn("Ich habe Dokument " + daten.nummer(rechnung) + " bezahlt")
                        .plan(),
                true);
        assertThat(Deutsch.von(nimmAn(frage).text()))
                .isEqualTo("„Reifenwechsel“ ist schon als bezahlt gekennzeichnet.");
    }

    private String offene() {
        return Deutsch.von(nimmAn("Welche Rechnungen sind noch offen?").text());
    }

    private @Nullable Ergebnis nimmAn(String nachricht) {
        return Zugriff.alsPerson(erika, () -> katalog.nimmAn(erika, nachricht, null, List.of()));
    }

    private <A> void fuehreAus(Plan<A> plan, boolean hin) {
        Zugriff.alsDienst(() -> {
            transaktion.executeWithoutResult(status -> {
                if (hin) {
                    plan.art().fuehreAus(erika, plan.angaben());
                } else {
                    plan.art().nimmZurueck(erika, plan.angaben());
                }
            });
            return true;
        });
    }

    private UUID rechnung(String titel) {
        UUID dokument = dokument(titel);
        fakt(
                dokument,
                "frist",
                "Zahlbar bis",
                LocalDate.now(uhr).plusDays(3 + angelegt.size()).toString(),
                "text");
        return dokument;
    }

    private UUID dokument(String titel) {
        UUID dokument = daten.dokument(daten.ordner(null), null);
        angelegt.add(dokument);
        aendere("update dokument set titel = ? where id = ?", titel, dokument);
        aendere("insert into dokument_besitzer (dokument_id, person_id) values (?, ?)", dokument, erika);
        aendere("insert into seite (dokument_id, nr, text, gewinnung) values (?, 1, 'x', 'struktur')", dokument);
        return dokument;
    }

    private void fakt(UUID dokument, String art, @Nullable String bezeichnung, String wert, String pruefung) {
        aendere("""
                insert into fakt (dokument_id, seite, anfang, ende, art, bezeichnung, wert, vergleichswert, pruefung)
                select ?, 1, count(*), count(*) + 1, ?, ?, ?, ?, ? from fakt where dokument_id = ?
                """, dokument, art, bezeichnung, wert, wert, pruefung, dokument);
    }

    private void aendere(String befehl, Object... werte) {
        Zugriff.alsDienst(() -> jdbc.sql(befehl).params(werte).update());
    }
}
