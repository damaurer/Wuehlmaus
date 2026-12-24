package io.github.damaurer.wuehlmaus.dokumente;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Aehnliche.Aehnliches;
import io.github.damaurer.wuehlmaus.testsatz.Testsatz;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

@SpringBootTest
@Import(Datenbankcontainer.class)
class AehnlicheTest {

    private static final String RECHNUNG = """
            Muster Mobilfunk GmbH, Musterstraße 1, 12345 Musterstadt
            Mobilfunkrechnung Kundennummer 4711 0815, Rechnungsnummer %s
            Rechnungsdatum %s. Grundgebühr %s EUR, Verbindungen 0,00 EUR
            Der Betrag wird von Ihrem Konto DE02 1203 0000 0000 2020 51 abgebucht.
            """;

    private static final String APRIL = RECHNUNG.formatted("2025-0400981", "01.04.2025", "19,99");
    private static final String MAI = RECHNUNG.formatted("2025-0501234", "01.05.2025", "24,98");

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private Aehnliche aehnliche;

    /** Auch nicht Gehaltsabrechnungen, die sich nur in Monat und Datum unterscheiden. */
    @Test
    void keineZweiTestdokumenteGeltenAlsDasselbe() {
        var daten = new Testdokumente(jdbc);
        UUID erika = daten.person("Erika");
        List<UUID> alle = Testsatz.dokumente().stream()
                .map(d -> dokument(daten, d.name(), d.datum(), String.join(" ", d.seiten())))
                .toList();
        assertThat(alle)
                .hasSizeGreaterThan(50)
                .allSatisfy(d -> assertThat(zu(erika, d)).isEmpty());
    }

    @Test
    void lesefehlerAendernNichtsAberEineAndereRechnungIstEineAndere() {
        String gescannt =
                APRIL.replace("Mobilfunkrechnung", "Mobi1funkrechnung").replace("Musterstraße", "Musterstrabe");
        assertThat(Aehnliche.vermutlichDasselbe(APRIL, gescannt)).isTrue();
        assertThat(Aehnliche.vermutlichDasselbe(APRIL, MAI)).isFalse();
        assertThat(Aehnliche.vermutlichDasselbe("", "")).isFalse();
    }

    @Test
    void derHinweisNenntNurWasDiePersonSehenDarf() {
        var daten = new Testdokumente(jdbc);
        UUID erika = daten.person("Erika");
        UUID max = daten.person("Max");
        LocalDate april = LocalDate.of(2025, 4, 1);
        UUID original = dokument(daten, "Original", april, APRIL);
        UUID scan = dokument(daten, "Scan", april, APRIL.replace("Grundgebühr", "Grundgebuhr"));
        dokument(daten, "Mai", LocalDate.of(2025, 5, 1), MAI);
        dokument(daten, "Anderes vom selben Tag", april, MAI);

        assertThat(zu(erika, original)).containsExactly(new Aehnliches(daten.nummer(scan), "Scan"));
        assertThat(zu(erika, scan)).containsExactly(new Aehnliches(daten.nummer(original), "Original"));

        daten.beschraenkeDokument(scan, erika);
        assertThat(zu(erika, original)).hasSize(1);
        assertThat(zu(max, original)).isEmpty();
    }

    private List<Aehnliches> zu(UUID person, UUID dokument) {
        return Zugriff.alsPerson(person, () -> aehnliche.zu(person, dokument));
    }

    private static UUID dokument(Testdokumente daten, String titel, LocalDate datum, String text) {
        UUID dokument = daten.dokument(daten.ordner(null), null);
        daten.aendere("update dokument set titel = ?, datum = ? where id = ?", titel, datum, dokument);
        daten.aendere(
                "insert into seite (dokument_id, nr, text, gewinnung) values (?, 1, ?, 'struktur')", dokument, text);
        return dokument;
    }
}
