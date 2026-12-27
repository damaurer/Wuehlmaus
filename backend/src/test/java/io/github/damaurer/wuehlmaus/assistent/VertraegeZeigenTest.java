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
import java.util.ArrayList;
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
class VertraegeZeigenTest {

    @Autowired
    private Funktionskatalog katalog;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private Clock uhr;

    private final List<UUID> angelegt = new ArrayList<>();
    private Testdokumente daten;
    private UUID erika;
    private LocalDate heute;

    @BeforeEach
    void legeAn() {
        daten = new Testdokumente(jdbc);
        erika = daten.person("Erika " + UUID.randomUUID());
        heute = LocalDate.now(uhr);
        // Gemeinsame Verträge aus anderen Tests stünden hier mit in den Listen.
        aendere("delete from fakt where art = 'vertrag'");
        aendere("update dokument set dokumenttyp_id = null");
    }

    @AfterEach
    void raeumeAuf() {
        aendere("delete from fakt where dokument_id = any (?)", (Object) angelegt.toArray(UUID[]::new));
    }

    @Test
    void nenntVertraegeKostenUndKuendigungstage() {
        assertThat(Deutsch.von(frage("Welche Verträge habe ich?").text()))
                .startsWith("Ich habe keinen laufenden Vertrag");
        LocalDate beginn = heute.minusMonths(10);
        UUID internet = vertrag(
                "Internet",
                "KOSTEN 1039.95 MONAT",
                "BEGINN " + beginn,
                "LAUFZEIT 12",
                "VERLAENGERUNG 12",
                "FRIST 1 MONATE LAUFZEITENDE");
        UUID verein = vertrag("Verein", "FRIST 1 MONATE JEDERZEIT");
        UUID offen = vertrag("Abo", "KOSTEN 12.00 JAHR");
        String bis = DateTimeFormatter.ofPattern("dd.MM.yyyy")
                .format(beginn.plusMonths(12).minusMonths(1).minusDays(1));

        Ergebnis kosten = frage("Was kosten meine Verträge im Monat?");
        assertThat(Deutsch.von(kosten.text()))
                .isEqualTo("""
                3 Verträge laufen und kosten zusammen 1.040,95 € im Monat. \
                Bei einem davon kenne ich die Kosten nicht, er fehlt in der Summe.

                Dokument %d: „Internet“, 1.039,95 € im Monat, kündigen bis spätestens %s
                Dokument %d: „Abo“, 1,00 € im Monat
                Dokument %d: „Verein“, jederzeit kündbar""".formatted(daten.nummer(internet), bis, daten.nummer(offen), daten.nummer(verein)));
        assertThat(kosten.sprung()).isEqualTo(Sprungziel.VERTRAEGE);

        vertrag("Arbeitsvertrag", "EINNAHME 3000.00 MONAT", "FRIST 1 MONATE QUARTALSENDE");
        Ergebnis kuendigen = frage("Welche Verträge kann ich bald kündigen?");
        assertThat(Deutsch.von(kuendigen.text())).isEqualTo("""
                Ein Kündigungstag liegt in den nächsten drei Monaten:

                Dokument %d: „Internet“, 1.039,95 € im Monat, kündigen bis spätestens %s

                Ein weiterer Vertrag ist jederzeit kündbar. Bei einem Vertrag fehlen Angaben zum Rechnen.""".formatted(daten.nummer(internet), bis));
        assertThat(kuendigen.gezeigt()).extracting(d -> d.id()).containsExactly(internet);
    }

    @Test
    void nenntAuchKuendigungstageAusAnderenDokumenten() {
        UUID brief = dokument("Preiserhöhung", "Kündigung bis", heute.plusDays(9));

        assertThat(Deutsch.von(frage("Zeig mir die Kündigungsfristen").text()))
                .contains("Dokument %d: „Preiserhöhung“, Kündigung bis: ".formatted(daten.nummer(brief)));
    }

    private UUID vertrag(String titel, String... angaben) {
        UUID dokument = daten.dokument(daten.ordner(null), null);
        angelegt.add(dokument);
        aendere("""
                update dokument set titel = ?, dokumenttyp_id = (select id from dokumenttyp where name = 'Vertrag')
                 where id = ?
                """, titel, dokument);
        aendere("insert into dokument_besitzer (dokument_id, person_id) values (?, ?)", dokument, erika);
        aendere("insert into seite (dokument_id, nr, text, gewinnung) values (?, 1, 'x', 'struktur')", dokument);
        aendere("""
                insert into fakt (dokument_id, seite, anfang, ende, art, wert, vergleichswert, pruefung)
                select ?, 1, nr, nr + 1, 'vertrag', 'x', wert, 'text'
                  from unnest(cast(? as text[])) with ordinality angabe (wert, nr)
                """, dokument, angaben);
        return dokument;
    }

    private Ergebnis frage(String nachricht) {
        return Zugriff.alsPerson(erika, () -> katalog.nimmAn(erika, nachricht, null, List.of()));
    }

    private UUID dokument(String titel, String bezeichnung, LocalDate tag) {
        UUID dokument = daten.dokument(daten.ordner(null), null);
        angelegt.add(dokument);
        aendere("update dokument set titel = ? where id = ?", titel, dokument);
        aendere("insert into dokument_besitzer (dokument_id, person_id) values (?, ?)", dokument, erika);
        aendere("insert into seite (dokument_id, nr, text, gewinnung) values (?, 1, 'x', 'struktur')", dokument);
        aendere("""
                insert into fakt (dokument_id, seite, anfang, ende, art, bezeichnung, wert, vergleichswert, pruefung)
                values (?, 1, 0, 1, 'frist', ?, ?, ?, 'text')
                """, dokument, bezeichnung, tag.toString(), tag.toString());
        return dokument;
    }

    private void aendere(String befehl, Object... werte) {
        Zugriff.alsDienst(() -> jdbc.sql(befehl).params(werte).update());
    }
}
